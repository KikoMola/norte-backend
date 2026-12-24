package com.norte.sales.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.norte.support.ApiTest;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;

/** Presupuestos: alta, envío, aceptación y rechazo (paso 3.3). */
class QuotesApiTests extends ApiTest {

	@Test
	void aQuoteIsNumberedPricedAndCanBeChangedUntilTheCustomerAnswers() throws Exception {
		String customer = customer();
		var created = postAs("/quotes", quote(customer, line(null, "3", "19.99")));
		created.andExpect(status().isCreated())
			.andExpect(header().string("Location", startsWith("/api/v1/quotes/")))
			.andExpect(jsonPath("$.number").value("P2026-00001"))
			.andExpect(jsonPath("$.status").value("draft"))
			.andExpect(jsonPath("$.customer.name").value("Distribuciones Turia S.L."))
			.andExpect(jsonPath("$.totals.base.amount").value("59.97"))
			.andExpect(jsonPath("$.totals.vat.amount").value("12.59"))
			.andExpect(jsonPath("$.totals.total.amount").value("72.56"));
		String id = id(created);

		postAs("/quotes/" + id + "/send", "{\"byEmail\": false}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("sent"))
			.andExpect(jsonPath("$.sentTo").doesNotExist());
		// Si se cambia, hay que volver a enviarlo.
		putAs("/quotes/" + id, quote(customer, line(null, "1", "10")), "\"1\"").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("draft"))
			.andExpect(jsonPath("$.lines", hasSize(1)));
		putAs("/quotes/" + id, quote(customer, line(null, "1", "10")), "\"1\"")
			.andExpect(status().isPreconditionFailed());
	}

	@Test
	void sendingItEmailsThePdf() throws Exception {
		String id = id(postAs("/quotes", quote(customer(), line(null, "1", "10"))));

		postAs("/quotes/" + id + "/send", "{\"message\": \"Quedo a la espera\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.sentTo").value("pagos@turia.test"));
		getAs("/quotes/" + id + "/pdf").andExpect(status().isOk()).andExpect(jsonPath("$.url").isNotEmpty());
	}

	@Test
	void acceptingItCreatesTheOrder() throws Exception {
		String tile = product("AZU-1", "product", "20");
		String id = id(postAs("/quotes", quote(customer(), line(tile, "2", "20"))));

		var accepted = actAs("/quotes/" + id + "/accept", 0);
		accepted.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("accepted"))
			.andExpect(jsonPath("$.salesOrder.number").value(startsWith("PV")));
		String order = read(accepted, "$.salesOrder.id");
		getAs("/sales-orders/" + order).andExpect(jsonPath("$.quote.number").value("P2026-00001"))
			.andExpect(jsonPath("$.lines[0].needsDelivery").value(true))
			.andExpect(jsonPath("$.totals.total.amount").value("48.40"));

		actAs("/quotes/" + id + "/accept", 1).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("quote.closed"));
		mvc.perform(delete(API + "/quotes/" + id).with(userOf(TENANT_A)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("quote.not_draft"));
	}

	@Test
	void rejectedAndExpiredQuotesAreFoundByTheirFilter() throws Exception {
		String customer = customer();
		String lost = id(postAs("/quotes", quote(customer, line(null, "1", "10"))));
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
			.post(API + "/quotes/" + lost + "/reject")
			.with(userOf(TENANT_A))
			.header("If-Match", "\"0\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"reason\": \"Precio\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.rejectionReason").value("Precio"));
		postAs("/quotes", quote(customer, line(null, "1", "10")).replace("2026-11-02", "2020-01-02")
			.replace("2099-12-31", "2020-01-31")).andExpect(jsonPath("$.expired").value(true));

		getAs("/quotes").andExpect(jsonPath("$.items", hasSize(1)))
			.andExpect(jsonPath("$.items[0].number").value("P2020-00001"));
		getAs("/quotes?status=rejected").andExpect(jsonPath("$.items[*].id").value(contains(lost)));
		getAs("/quotes?status=all&q=turia&limit=1").andExpect(jsonPath("$.items", hasSize(1)))
			.andExpect(jsonPath("$.pageInfo.hasNext").value(true));
		getAs("/search?q=P2026").andExpect(jsonPath("$.items", hasSize(0)))
			.andExpect(jsonPath("$.documents[0].kind").value("quote"));
	}

	@Test
	void invalidDataIs422() throws Exception {
		postAs("/quotes", quote(supplier(), line(null, "-1", "10")).replace("2099-12-31", "2020-01-01"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].code").value(
					contains("quote.valid_until.before_date", "invoice.customer.invalid", "quantity.negative")));
	}

	@Test
	void otherTenantsAndRolesWithoutPermissionSeeNothing() throws Exception {
		String id = id(postAs("/quotes", quote(customer(), line(null, "1", "10"))));
		getAsOther("/quotes?status=all").andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/quotes/" + id).andExpect(status().isNotFound());
		assertThat(id).isNotBlank();
	}

	private static String quote(String customer, String lines) {
		return """
				{"customerId": "%s", "issueDate": "2026-11-02", "validUntil": "2099-12-31", "lines": [%s]}"""
			.formatted(customer, lines);
	}

}
