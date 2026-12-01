package com.norte.invoicing.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.norte.support.IntegrationTest;
import com.norte.support.MailpitContainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Facturas: borradores, emisión, inmutabilidad, PDF, envío y cobros (pasos 1.13 a 1.17). */
class InvoicesApiTests extends IntegrationTest {

	private static final String PATH = "/api/v1/invoices";

	@Autowired
	MailpitContainer mailpit;

	private String customer;

	private String vatGeneral;

	private String vatReduced;

	@BeforeEach
	void createCustomer() throws Exception {
		customer = id(mvc.perform(post("/api/v1/companies").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"name": "Distribuciones Turia S.L.", "taxId": "B46000006", "email": "pagos@turia.test",
					 "address": {"line1": "Calle Colón 1", "postalCode": "46004", "city": "Valencia", "country": "ES"}}""")));
		vatGeneral = taxTypeId("IVA general");
		vatReduced = taxTypeId("IVA reducido");
	}

	@Test
	void aDraftHasNoNumberAndPreviewsItsTotals() throws Exception {
		mvc.perform(create(draft("2026-11-30", List.of(line("Mantenimiento", "2", "120", vatGeneral),
				line("Recambios", "3", "10.50", vatReduced)))))
			.andExpect(status().isCreated())
			.andExpect(header().string("ETag", "\"0\""))
			.andExpect(jsonPath("$.status").value("draft"))
			.andExpect(jsonPath("$.number").doesNotExist())
			.andExpect(jsonPath("$.series.code").value("F"))
			.andExpect(jsonPath("$.customer.name").value("Distribuciones Turia S.L."))
			.andExpect(jsonPath("$.lines[0].vatRate").value("21"))
			.andExpect(jsonPath("$.lines[1].base.amount").value("31.50"))
			.andExpect(jsonPath("$.taxes[*].amount.amount").value(contains("50.40", "3.15")))
			.andExpect(jsonPath("$.totals.total.amount").value("325.05"))
			.andExpect(jsonPath("$.events[*].kind").value(contains("created")));
	}

	@Test
	void issuingAssignsCorrelativeNumbersFreezesEverythingAndChainsTheHash() throws Exception {
		String first = createDraft();
		MvcResult issued = mvc.perform(issue(first, "\"0\""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("issued"))
			.andExpect(jsonPath("$.number").value("F2026-00001"))
			.andExpect(jsonPath("$.hash").value(matchesPattern("[0-9a-f]{64}")))
			.andExpect(jsonPath("$.paymentMethodName").value("Transferencia al contado"))
			.andExpect(jsonPath("$.dueDates[0].date").value("2026-11-30"))
			.andExpect(jsonPath("$.dueDates[0].amount.amount").value("290.40"))
			.andExpect(jsonPath("$.taxes[0].amount.amount").value("50.40"))
			.andExpect(jsonPath("$.paymentStatus").value("unpaid"))
			.andExpect(jsonPath("$.events[*].kind").value(contains("created", "issued")))
			.andReturn();
		String firstHash = JsonPath.read(issued.getResponse().getContentAsString(), "$.hash");

		String second = createDraft();
		mvc.perform(issue(second, "\"0\"")).andExpect(jsonPath("$.number").value("F2026-00002"));
		String previous = database.asTenant(TENANT_A)
			.queryForObject("select previous_hash from invoicing.invoice where id = ?::uuid", String.class, second);
		assertThat(previous).isEqualTo(firstHash);

		mvc.perform(get(PATH + "/" + first + "/pdf").with(userOf(TENANT_A)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.url").value(matchesPattern("https?://.+F2026-00001\\.pdf.*")));
		mvc.perform(get(PATH).param("status", "issued").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].number").value(contains("F2026-00002", "F2026-00001")));
	}

	@Test
	void anIssuedInvoiceIsImmutableEvenForTheDatabaseOwner() throws Exception {
		String invoice = createDraft();
		mvc.perform(issue(invoice, "\"0\"")).andExpect(status().isOk());

		mvc.perform(put(PATH + "/" + invoice).with(userOf(TENANT_A))
			.header("If-Match", "\"2\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content(draft("2026-11-30", List.of(line("Otra cosa", "1", "1", vatGeneral)))))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("invoice.not_draft"));
		mvc.perform(delete(PATH + "/" + invoice).with(userOf(TENANT_A))).andExpect(status().isConflict());
		mvc.perform(issue(invoice, "\"2\"")).andExpect(status().isConflict());

		var asOwner = database.asTenant(TENANT_A);
		assertThatThrownBy(
				() -> asOwner.update("update invoicing.invoice set total = 0 where id = ?::uuid", invoice))
			.hasMessageContaining("no se puede modificar");
		assertThatThrownBy(() -> asOwner.update("update invoicing.invoice_line set unit_price = 0 where invoice_id = ?::uuid",
				invoice))
			.hasMessageContaining("no se pueden modificar");
		assertThatThrownBy(() -> asOwner.update("delete from invoicing.invoice where id = ?::uuid", invoice))
			.hasMessageContaining("no se puede borrar");
	}

	@Test
	void aDraftCanChangeAndBeDeletedAndDoesNotConsumeANumber() throws Exception {
		String invoice = createDraft();
		mvc.perform(put(PATH + "/" + invoice).with(userOf(TENANT_A))
			.header("If-Match", "\"0\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content(draft("2026-11-30", List.of(line("Solo esto", "1", "100", vatGeneral)))))
			.andExpect(status().isOk())
			.andExpect(header().string("ETag", "\"1\""))
			.andExpect(jsonPath("$.totals.total.amount").value("121.00"));
		mvc.perform(delete(PATH + "/" + invoice).with(userOf(TENANT_A))).andExpect(status().isNoContent());

		mvc.perform(issue(createDraft(), "\"0\"")).andExpect(jsonPath("$.number").value("F2026-00001"));
	}

	@Test
	void theFiscalYearFollowsTheSettingsAndNumbersRestartEachYear() throws Exception {
		mvc.perform(issue(createDraft("2026-12-31"), "\"0\"")).andExpect(jsonPath("$.number").value("F2026-00001"));
		mvc.perform(issue(createDraft("2027-01-02"), "\"0\"")).andExpect(jsonPath("$.number").value("F2027-00001"));
	}

	@Test
	void invalidDraftsAndIssuesAre422() throws Exception {
		String supplier = id(mvc.perform(post("/api/v1/companies").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\": \"Proveedor\", \"taxId\": \"B12345674\", \"isCustomer\": false, \"isSupplier\": true}")));
		mvc.perform(create(draft("2026-11-30", List.of(line(" ", "0", "-1", vatGeneral))).replace(customer, supplier)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.containsInAnyOrder("customerId",
					"lines[0].description", "lines[0].quantity", "lines[0].unitPrice")));
		// Antes de septiembre de 2012 el IVA general sembrado no tiene tramo.
		mvc.perform(create(draft("2010-01-01", List.of(line("Antigua", "1", "1", vatGeneral)))))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("invoice.tax_rate.missing"));

		String empty = id(mvc.perform(create(draft("2026-11-30", List.of()))));
		mvc.perform(issue(empty, "\"0\""))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("invoice.lines.empty"));
	}

	@Test
	void collectsPartiallyAndInFullAndCanUndoACollection() throws Exception {
		String invoice = createDraft();
		mvc.perform(issue(invoice, "\"0\"")).andExpect(status().isOk());

		MvcResult partial = mvc.perform(collect(invoice, "2026-12-05", "100.40"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.paymentStatus").value("partial"))
			.andExpect(jsonPath("$.totals.outstanding.amount").value("190.00"))
			.andReturn();
		mvc.perform(collect(invoice, "2026-12-06", "190.01"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("payment.amount.exceeds"));
		mvc.perform(collect(invoice, "2026-12-06", "190"))
			.andExpect(jsonPath("$.paymentStatus").value("paid"))
			.andExpect(jsonPath("$.overdue").value(false))
			.andExpect(jsonPath("$.payments", hasSize(2)));

		String paymentId = JsonPath.read(partial.getResponse().getContentAsString(), "$.payments[0].id");
		mvc.perform(delete(PATH + "/" + invoice + "/payments/" + paymentId).with(userOf(TENANT_A)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.paymentStatus").value("partial"))
			.andExpect(jsonPath("$.totals.paid.amount").value("190.00"))
			.andExpect(jsonPath("$.events[*].kind")
				.value(contains("created", "issued", "payment", "payment", "payment_removed")));

		mvc.perform(collect(createDraft(), "2026-12-05", "1"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("invoice.not_issued"));
	}

	@Test
	void sendsThePdfByMailToTheCustomer() throws Exception {
		String invoice = createDraft();
		mvc.perform(issue(invoice, "\"0\"")).andExpect(status().isOk());
		String to = "facturas-" + UUID.randomUUID() + "@turia.test";

		mvc.perform(post(PATH + "/" + invoice + "/send").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"to\": \"" + to + "\", \"message\": \"Gracias por tu confianza.\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.sentAt").exists())
			.andExpect(jsonPath("$.events[-1].kind").value("sent"))
			.andExpect(jsonPath("$.events[-1].detail").value(to));

		String search = mailpit("/search?query=" + URLEncoder.encode("to:\"" + to + "\"", StandardCharsets.UTF_8));
		assertThat((Integer) JsonPath.read(search, "$.messages.length()")).isEqualTo(1);
		String messageId = JsonPath.read(search, "$.messages[0].ID");
		String message = mailpit("/message/" + messageId);
		assertThat((String) JsonPath.read(message, "$.Subject")).contains("F2026-00001");
		assertThat((String) JsonPath.read(message, "$.Text")).contains("Gracias por tu confianza.");
		assertThat((String) JsonPath.read(message, "$.Attachments[0].FileName")).isEqualTo("F2026-00001.pdf");
		assertThat((String) JsonPath.read(message, "$.Attachments[0].ContentType")).isEqualTo("application/pdf");
	}

	@Test
	void summarisesTheMonthTheOutstandingAndTheOverdueForTheHomePage() throws Exception {
		java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Madrid"));
		mvc.perform(issue(createDraft(today.toString()), "\"0\"")).andExpect(status().isOk());
		String old = createDraft(today.minusDays(40).toString());
		mvc.perform(issue(old, "\"0\"")).andExpect(status().isOk());
		mvc.perform(collect(old, today.toString(), "90.40")).andExpect(status().isCreated());
		createDraft(today.toString());

		mvc.perform(get(PATH + "/summary").with(userOf(TENANT_A)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.month").value(java.time.YearMonth.from(today).toString()))
			.andExpect(jsonPath("$.invoicesThisMonth").value(1))
			.andExpect(jsonPath("$.outstanding.amount").value("490.40"))
			.andExpect(jsonPath("$.overdue.amount").value("200.00"))
			.andExpect(jsonPath("$.overdueCount").value(1))
			.andExpect(jsonPath("$.monthly", hasSize(6)))
			.andExpect(jsonPath("$.monthly[5].month").value(java.time.YearMonth.from(today).toString()));
	}

	@Test
	void anotherTenantNeitherSeesNorTouchesThem() throws Exception {
		String invoice = createDraft();
		mvc.perform(get(PATH + "/" + invoice).with(userOf(TENANT_B, "bruno"))).andExpect(status().isNotFound());
		mvc.perform(issue(invoice, "\"0\"").with(userOf(TENANT_B, "bruno"))).andExpect(status().isNotFound());
		mvc.perform(get(PATH).with(userOf(TENANT_B, "bruno"))).andExpect(jsonPath("$.items", hasSize(0)));
		// Ni su cliente ni sus tipos de IVA valen en el otro tenant.
		mvc.perform(post(PATH).with(userOf(TENANT_B, "bruno"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(draft("2026-11-30", List.of(line("X", "1", "1", vatGeneral)))))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.containsInAnyOrder("customerId",
					"lines[0].taxTypeId")));
	}

	@Test
	void eachActionNeedsItsPermission() throws Exception {
		mvc.perform(get(PATH).with(userOf(TENANT_A, "pepe", "guest"))).andExpect(status().isForbidden());
		mvc.perform(post(PATH).with(userOf(TENANT_A, "pepe", "guest"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(draft("2026-11-30", List.of()))).andExpect(status().isForbidden());
	}

	private String createDraft() throws Exception {
		return createDraft("2026-11-30");
	}

	/** 2 × 120 € al 21 % = 240 + 50,40 de IVA = 290,40 €. */
	private String createDraft(String date) throws Exception {
		return id(mvc.perform(create(draft(date, List.of(line("Mantenimiento", "2", "120", vatGeneral))))));
	}

	private String draft(String date, List<String> lines) {
		return """
				{"issueDate": "%s", "customerId": "%s", "lines": [%s]}""".formatted(date, customer,
				String.join(",", lines));
	}

	private static String line(String description, String quantity, String price, String taxType) {
		return """
				{"description": "%s", "quantity": "%s", "unit": "unit",
				 "unitPrice": {"amount": "%s", "currency": "EUR"}, "taxTypeId": "%s"}"""
			.formatted(description, quantity, price, taxType);
	}

	private static MockHttpServletRequestBuilder create(String body) {
		return post(PATH).with(userOf(TENANT_A)).contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private static MockHttpServletRequestBuilder issue(String invoice, String etag) {
		return post(PATH + "/" + invoice + "/issue").with(userOf(TENANT_A)).header("If-Match", etag);
	}

	private static MockHttpServletRequestBuilder collect(String invoice, String paidOn, String amount) {
		return post(PATH + "/" + invoice + "/payments").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"paidOn\": \"%s\", \"amount\": {\"amount\": \"%s\", \"currency\": \"EUR\"}}".formatted(paidOn,
					amount));
	}

	private String taxTypeId(String name) throws Exception {
		String body = mvc.perform(get("/api/v1/settings/tax-types").with(userOf(TENANT_A)))
			.andReturn()
			.getResponse()
			.getContentAsString();
		List<String> ids = JsonPath.read(body, "$.items[?(@.name == '" + name + "')].id");
		return ids.getFirst();
	}

	private static String id(org.springframework.test.web.servlet.ResultActions result) throws Exception {
		return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
	}

	private String mailpit(String path) throws Exception {
		try (var http = HttpClient.newHttpClient()) {
			return http.send(HttpRequest.newBuilder(URI.create(mailpit.apiUrl() + path)).build(),
					HttpResponse.BodyHandlers.ofString()).body();
		}
	}

}
