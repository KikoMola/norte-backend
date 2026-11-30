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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Tipos impositivos con sus tramos de vigencia (paso 1.12). */
class TaxTypesApiTests extends IntegrationTest {

	private static final String PATH = "/api/v1/settings/tax-types";

	private static final String CANARY = """
			{"kind": "vat", "name": "IGIC general", "rates": [
			  {"validFrom": "2020-01-01", "rate": "7"},
			  {"validFrom": "2027-01-01", "rate": "7.5"}]}""";

	@Test
	void aNewTenantStartsWithTheSpanishRatesAndTheCurrentOneOfEach() throws Exception {
		mvc.perform(get(PATH).with(userOf(TENANT_A, "ana", "admin")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items", hasSize(7)))
			.andExpect(jsonPath("$.items[0].kind").value("vat"))
			.andExpect(jsonPath("$.items[?(@.name == 'IVA general')].isDefault").value(contains(true)))
			.andExpect(jsonPath("$.items[?(@.name == 'IVA general')].currentRate.rate").value(contains("21")))
			.andExpect(jsonPath("$.items[?(@.name == 'IVA general')].currentRate.equivalenceSurcharge")
				.value(contains("5.2")))
			.andExpect(jsonPath("$.items[?(@.name == 'IRPF profesionales')].currentRate.rate").value(contains("15")))
			.andExpect(jsonPath("$.items[?(@.name == 'IRPF profesionales')].isDefault").value(contains(true)));
	}

	@Test
	void createsATypeWithAFuturePeriodAndPicksTheOneInEffectToday() throws Exception {
		mvc.perform(post(PATH).with(userOf(TENANT_A, "ana", "admin")).contentType(MediaType.APPLICATION_JSON).content(CANARY))
			.andExpect(status().isCreated())
			.andExpect(header().exists("Location"))
			.andExpect(header().string("ETag", "\"0\""))
			.andExpect(jsonPath("$.rates[0].validFrom").value("2027-01-01"))
			.andExpect(jsonPath("$.currentRate.rate").value("7"))
			.andExpect(jsonPath("$.isDefault").value(false));
	}

	@Test
	void updatesNameAndPeriodsWithIfMatchAndMovesTheDefault() throws Exception {
		String id = JsonPath.read(mvc.perform(post(PATH).with(userOf(TENANT_A, "ana", "admin"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(CANARY)).andReturn().getResponse().getContentAsString(), "$.id");

		String changed = """
				{"kind": "vat", "name": "IGIC", "isDefault": true, "rates": [
				  {"validFrom": "2020-01-01", "rate": "7", "equivalenceSurcharge": "0"}]}""";
		mvc.perform(put(PATH + "/" + id).with(userOf(TENANT_A, "ana", "admin"))
			.header("If-Match", "\"0\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content(changed))
			.andExpect(status().isOk())
			.andExpect(header().string("ETag", "\"1\""))
			.andExpect(jsonPath("$.name").value("IGIC"))
			.andExpect(jsonPath("$.rates", hasSize(1)))
			.andExpect(jsonPath("$.isDefault").value(true));
		mvc.perform(put(PATH + "/" + id).with(userOf(TENANT_A, "ana", "admin"))
			.header("If-Match", "\"0\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content(changed)).andExpect(status().isPreconditionFailed());

		// Solo hay uno de IVA por defecto: «IVA general» ha dejado de serlo.
		mvc.perform(get(PATH).with(userOf(TENANT_A, "ana", "admin")))
			.andExpect(jsonPath("$.items[?(@.kind == 'vat' && @.isDefault == true)].name").value(contains("IGIC")));
	}

	@Test
	void invalidTypesAre422WithEveryFieldMarked() throws Exception {
		mvc.perform(post(PATH).with(userOf(TENANT_A, "ana", "admin")).contentType(MediaType.APPLICATION_JSON).content("""
				{"kind": "withholding", "name": "iva general", "rates": [
				  {"validFrom": "2020-01-01", "rate": "150"},
				  {"validFrom": "2020-01-01", "rate": "15", "equivalenceSurcharge": "1"}]}"""))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].field").value(contains("name", "rates[0].rate", "rates[1].validFrom",
					"rates[1].equivalenceSurcharge")))
			.andExpect(jsonPath("$.errors[0].code").value("tax_type.name.duplicate"));

		String id = JsonPath.read(mvc.perform(post(PATH).with(userOf(TENANT_A, "ana", "admin"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(CANARY)).andReturn().getResponse().getContentAsString(), "$.id");
		mvc.perform(put(PATH + "/" + id).with(userOf(TENANT_A, "ana", "admin"))
			.header("If-Match", "\"0\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content(CANARY.replace("\"vat\"", "\"withholding\"")))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("tax_type.kind.immutable"));
	}

	@Test
	void anotherTenantNeitherSeesNorChangesThem() throws Exception {
		String id = JsonPath.read(mvc.perform(post(PATH).with(userOf(TENANT_A, "ana", "admin"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(CANARY)).andReturn().getResponse().getContentAsString(), "$.id");

		mvc.perform(get(PATH).with(userOf(TENANT_B, "bruno", "admin")))
			.andExpect(jsonPath("$.items", hasSize(7)))
			.andExpect(jsonPath("$.items[?(@.name == 'IGIC general')]").isEmpty());
		mvc.perform(get(PATH + "/" + id).with(userOf(TENANT_B, "bruno", "admin"))).andExpect(status().isNotFound());
		mvc.perform(put(PATH + "/" + id).with(userOf(TENANT_B, "bruno", "admin"))
			.header("If-Match", "\"0\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content(CANARY)).andExpect(status().isNotFound());
	}

	@Test
	void readingNeedsSettingsReadAndChangingNeedsSettingsEdit() throws Exception {
		mvc.perform(get(PATH).with(userOf(TENANT_A, "pepe", "guest"))).andExpect(status().isForbidden());
		mvc.perform(get(PATH).with(userOf(TENANT_A, "pepe", "user"))).andExpect(status().isOk());
		mvc.perform(create(CANARY).with(userOf(TENANT_A, "pepe", "user"))).andExpect(status().isForbidden());
	}

	@Test
	void provisioningAgainDoesNotDuplicateTheInitialTypes() throws Exception {
		provisioning.provisionData(TENANT_A, "Tenant A", null, java.util.Set.of());
		mvc.perform(get(PATH).with(userOf(TENANT_A, "ana", "admin"))).andExpect(jsonPath("$.items", hasSize(7)));
	}

	private static MockHttpServletRequestBuilder create(String body) {
		return post(PATH).contentType(MediaType.APPLICATION_JSON).content(body);
	}

}
