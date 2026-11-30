package com.norte.shared.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.norte.support.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;

/** Formas de pago con sus vencimientos (paso 1.12) y la forma de pago de una empresa. */
class PaymentMethodsApiTests extends IntegrationTest {

	private static final String PATH = "/api/v1/settings/payment-methods";

	private static final String THREE_PAYMENTS = """
			{"name": "Pagaré 30-60-90", "means": "other", "installments": [
			  {"days": 30, "percentage": "33.33"}, {"days": 60, "percentage": "33.33"},
			  {"days": 90, "percentage": "33.34"}]}""";

	@Test
	void aNewTenantStartsWithTheUsualMethodsAndOneDefault() throws Exception {
		mvc.perform(get(PATH).with(userOf(TENANT_A, "ana", "admin")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items", hasSize(5)))
			.andExpect(jsonPath("$.items[?(@.isDefault == true)].name").value(contains("Transferencia al contado")))
			.andExpect(jsonPath("$.items[?(@.name == 'Recibo domiciliado a 30 y 60 días')].installments[*].days")
				.value(contains(30, 60)));
	}

	@Test
	void createsUpdatesWithIfMatchAndMovesTheDefault() throws Exception {
		String id = JsonPath.read(mvc.perform(post(PATH).with(userOf(TENANT_A, "ana", "admin"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(THREE_PAYMENTS))
			.andExpect(status().isCreated())
			.andExpect(header().string("ETag", "\"0\""))
			.andExpect(jsonPath("$.installments[2].percentage").value("33.34"))
			.andReturn()
			.getResponse()
			.getContentAsString(), "$.id");

		mvc.perform(put(PATH + "/" + id).with(userOf(TENANT_A, "ana", "admin"))
			.header("If-Match", "\"0\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"name": "Pagaré a 60", "means": "other", "isDefault": true,
					 "installments": [{"days": 60, "percentage": "100"}]}"""))
			.andExpect(status().isOk())
			.andExpect(header().string("ETag", "\"1\""))
			.andExpect(jsonPath("$.installments", hasSize(1)))
			.andExpect(jsonPath("$.isDefault").value(true));

		mvc.perform(get(PATH).with(userOf(TENANT_A, "ana", "admin")))
			.andExpect(jsonPath("$.items[?(@.isDefault == true)].name").value(contains("Pagaré a 60")));
	}

	@Test
	void installmentsMustGoForwardAndAddUpToAHundred() throws Exception {
		mvc.perform(post(PATH).with(userOf(TENANT_A, "ana", "admin")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name": "Mal", "means": "transfer", "installments": [
				  {"days": 60, "percentage": "50"}, {"days": 30, "percentage": "50"}]}"""))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("installments[1].days"))
			.andExpect(jsonPath("$.errors[0].code").value("installment.days.order"));
		mvc.perform(post(PATH).with(userOf(TENANT_A, "ana", "admin")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name": "Mal", "means": "transfer", "installments": [{"days": 30, "percentage": "90"}]}"""))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("payment_method.installments.total"));
		mvc.perform(post(PATH).with(userOf(TENANT_A, "ana", "admin")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name": "TARJETA", "means": "card", "installments": [{"days": 0, "percentage": "100"}]}"""))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("payment_method.name.duplicate"));
	}

	@Test
	void aCompanyKeepsItsPaymentMethodOnlyIfItBelongsToTheTenant() throws Exception {
		String own = JsonPath.read(mvc.perform(post(PATH).with(userOf(TENANT_A, "ana", "admin"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(THREE_PAYMENTS)).andReturn().getResponse().getContentAsString(), "$.id");
		String foreign = JsonPath.read(mvc.perform(post(PATH).with(userOf(TENANT_B, "bruno", "admin"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(THREE_PAYMENTS)).andReturn().getResponse().getContentAsString(), "$.id");

		mvc.perform(post("/api/v1/companies").with(userOf(TENANT_A, "ana", "admin"))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Acme\",\"taxId\":\"B12345674\",\"paymentMethodId\":\"" + own + "\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.paymentMethodId").value(own));
		mvc.perform(post("/api/v1/companies").with(userOf(TENANT_A, "ana", "admin"))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Globex\",\"taxId\":\"B46000006\",\"paymentMethodId\":\"" + foreign + "\"}"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("paymentMethodId"));

		mvc.perform(get(PATH + "/" + foreign).with(userOf(TENANT_A, "ana", "admin"))).andExpect(status().isNotFound());
	}

	@Test
	void changingThemNeedsSettingsEdit() throws Exception {
		mvc.perform(post(PATH).with(userOf(TENANT_A, "pepe", "user"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(THREE_PAYMENTS)).andExpect(status().isForbidden());
	}

}
