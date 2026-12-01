package com.norte.crm.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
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
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.norte.support.IntegrationTest;
import com.norte.support.MailpitContainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Actividades del CRM y sus recordatorios por correo (paso 2.7). */
class ActivitiesApiTests extends IntegrationTest {

	private static final String PATH = "/api/v1/activities";

	private static final String ANA = "user-ana";

	@Autowired
	MailpitContainer mailpit;

	private String company;

	private String contact;

	private String opportunity;

	@BeforeEach
	void createCompanyAndOpportunity() throws Exception {
		company = id(mvc.perform(post("/api/v1/companies").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Cerámicas del Turia S.L.\",\"taxId\":\"B46000006\"}")));
		contact = id(mvc.perform(post("/api/v1/companies/{id}/contacts", company).with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"firstName\": \"Lucía\", \"lastName\": \"Serrano\"}")));
		List<String> stages = JsonPath.read(mvc.perform(get("/api/v1/settings/opportunity-stages")
			.with(userOf(TENANT_A))).andReturn().getResponse().getContentAsString(), "$.items[*].id");
		opportunity = id(mvc.perform(post("/api/v1/opportunities").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"title": "Renovación de prensas", "companyId": "%s", "amount": {"amount": "18400", "currency": "EUR"},
					 "expectedCloseDate": "2026-12-20", "ownerId": "%s", "stageId": "%s"}"""
				.formatted(company, ANA, stages.getFirst()))));
	}

	@Test
	void registersACallOnAnOpportunityAndTakesItsCompany() throws Exception {
		mvc.perform(create(activity("call", "Llamar a Lucía", "2026-12-02T09:00:00Z", null, null, contact,
				opportunity)))
			.andExpect(status().isCreated())
			.andExpect(header().string("ETag", "\"0\""))
			.andExpect(jsonPath("$.kind").value("call"))
			.andExpect(jsonPath("$.companyId").value(company))
			.andExpect(jsonPath("$.companyName").value("Cerámicas del Turia S.L."))
			.andExpect(jsonPath("$.contactName").value("Lucía Serrano"))
			.andExpect(jsonPath("$.opportunityTitle").value("Renovación de prensas"))
			.andExpect(jsonPath("$.ownerName").value("ana"))
			.andExpect(jsonPath("$.done").value(false));
	}

	@Test
	void needsALinkAndCoherentLinks() throws Exception {
		mvc.perform(create(activity("task", " ", "2026-12-02T09:00:00Z", null, null, null, null)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].field").value(contains("subject", "companyId")));
		mvc.perform(create(activity("task", "Sin empresa", "2026-12-02T09:00:00Z", null, null, contact, null)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].code").value(contains("activity.contact.requires_company")));
		String other = id(mvc.perform(post("/api/v1/companies").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Acme\",\"taxId\":\"B12345674\"}")));
		mvc.perform(create(activity("task", "Cruzada", "2026-12-02T09:00:00Z", null, other, null, opportunity)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].code").value(contains("activity.opportunity.other_company")));
	}

	@Test
	void listsByDayInTheCompanyTimeZoneAndByStatus() throws Exception {
		// 23:30 UTC del 1 de diciembre ya es el día 2 en Madrid.
		mvc.perform(create(activity("meeting", "Reunión tarde", "2026-12-01T23:30:00Z", null, company, null, null)));
		mvc.perform(create(activity("task", "Tarea día 1", "2026-12-01T10:00:00Z", null, company, null, null)));
		String done = id(mvc.perform(
				create(activity("email", "Enviar catálogo", "2026-12-01T08:00:00Z", null, company, null, null))));
		mvc.perform(post(PATH + "/" + done + "/complete").with(userOf(TENANT_A)).header("If-Match", "\"0\""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.done").value(true))
			.andExpect(jsonPath("$.doneAt").exists());

		mvc.perform(get(PATH).param("dueFrom", "2026-12-01").param("dueTo", "2026-12-01").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].subject").value(contains("Tarea día 1")));
		mvc.perform(get(PATH).param("dueTo", "2026-12-02").param("ownerId", ANA).with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].subject").value(contains("Tarea día 1", "Reunión tarde")));
		mvc.perform(get(PATH).param("status", "done").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].subject").value(contains("Enviar catálogo")));
		mvc.perform(get(PATH).param("status", "all").param("opportunityId", opportunity).with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items", hasSize(0)));
		mvc.perform(get(PATH).param("status", "all").param("limit", "1").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.pageInfo.hasNext").value(true));

		mvc.perform(post(PATH + "/" + done + "/reopen").with(userOf(TENANT_A)).header("If-Match", "\"1\""))
			.andExpect(jsonPath("$.done").value(false));
	}

	@Test
	void isUpdatedDeletedAndIsolatedByTenant() throws Exception {
		String id = id(mvc.perform(
				create(activity("task", "Preparar oferta", "2026-12-03T09:00:00Z", null, company, null, null))));
		mvc.perform(get(PATH + "/" + id).with(userOf(TENANT_B, "bruno"))).andExpect(status().isNotFound());

		mvc.perform(put(PATH + "/" + id).with(userOf(TENANT_A))
			.header("If-Match", "\"0\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content(activity("task", "Preparar oferta revisada", "2026-12-04T09:00:00Z", null, company, null, null)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.subject").value("Preparar oferta revisada"));
		mvc.perform(delete(PATH + "/" + id).with(userOf(TENANT_A)).header("If-Match", "\"0\""))
			.andExpect(status().isPreconditionFailed());
		mvc.perform(delete(PATH + "/" + id).with(userOf(TENANT_A)).header("If-Match", "\"1\""))
			.andExpect(status().isNoContent());
		mvc.perform(get(PATH + "/" + id).with(userOf(TENANT_A))).andExpect(status().isNotFound());
	}

	@Test
	void theOwnerGetsAnEmailReminderWhenItIsDue() throws Exception {
		String subject = "Llamar a Lucía " + UUID.randomUUID();
		Instant remindAt = Instant.now().plusSeconds(2).truncatedTo(ChronoUnit.SECONDS);
		mvc.perform(post(PATH).with(userOf(TENANT_A, "rosa"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(activity("call", subject, "2026-12-02T09:00:00Z", remindAt.toString(), company, contact, null)
				.replace(ANA, "user-rosa")))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.remindAt").exists());

		String query = URLEncoder.encode("subject:\"" + subject + "\"", StandardCharsets.UTF_8);
		String search = "";
		for (int i = 0; i < 60; i++) {
			search = mailpit("/search?query=" + query);
			if ((Integer) JsonPath.read(search, "$.messages.length()") > 0) {
				break;
			}
			Thread.sleep(500);
		}
		assertThat((Integer) JsonPath.read(search, "$.messages.length()")).isEqualTo(1);
		assertThat((String) JsonPath.read(search, "$.messages[0].To[0].Address")).isEqualTo("rosa@norte.test");
		String message = mailpit("/message/" + JsonPath.read(search, "$.messages[0].ID"));
		assertThat((String) JsonPath.read(message, "$.Text")).contains("Llamada").contains("Cerámicas del Turia");
	}

	@Test
	void aCompletedActivityIsNotReminded() throws Exception {
		String subject = "Ya hecha " + UUID.randomUUID();
		Instant remindAt = Instant.now().plusSeconds(2).truncatedTo(ChronoUnit.SECONDS);
		String id = id(mvc.perform(
				create(activity("task", subject, "2026-12-02T09:00:00Z", remindAt.toString(), company, null, null))));
		mvc.perform(post(PATH + "/" + id + "/complete").with(userOf(TENANT_A)).header("If-Match", "\"0\""))
			.andExpect(status().isOk());

		Thread.sleep(8000);
		String search = mailpit(
				"/search?query=" + URLEncoder.encode("subject:\"" + subject + "\"", StandardCharsets.UTF_8));
		assertThat((Integer) JsonPath.read(search, "$.messages.length()")).isZero();
	}

	@Test
	void needsTheCrmPermissions() throws Exception {
		mvc.perform(get(PATH).with(userOf(TENANT_A, "pepe", "guest"))).andExpect(status().isForbidden());
	}

	private String activity(String kind, String subject, String dueAt, String remindAt, String companyId,
			String contactId, String opportunityId) {
		return """
				{"kind": "%s", "subject": "%s", "dueAt": "%s", "remindAt": %s, "ownerId": "%s",
				 "companyId": %s, "contactId": %s, "opportunityId": %s}"""
			.formatted(kind, subject, dueAt, quoted(remindAt), ANA, quoted(companyId), quoted(contactId),
					quoted(opportunityId));
	}

	private static String quoted(String value) {
		return value == null ? "null" : "\"" + value + "\"";
	}

	private MockHttpServletRequestBuilder create(String body) {
		return post(PATH).with(userOf(TENANT_A)).contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private static String id(ResultActions result) throws Exception {
		return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
	}

	private String mailpit(String path) throws Exception {
		try (var http = HttpClient.newHttpClient()) {
			return http.send(HttpRequest.newBuilder(URI.create(mailpit.apiUrl() + path)).build(),
					HttpResponse.BodyHandlers.ofString()).body();
		}
	}

}
