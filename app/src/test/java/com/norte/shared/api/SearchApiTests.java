package com.norte.shared.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.norte.shared.domain.access.BusinessModule;
import com.norte.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;

/** Búsqueda global de la paleta de comandos (paso 2.8). */
class SearchApiTests extends IntegrationTest {

	private String company;

	@BeforeEach
	void createData() throws Exception {
		company = JsonPath.read(mvc.perform(post("/api/v1/companies").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Cerámicas del Turia S.L.\",\"taxId\":\"B46000006\"}"))
			.andReturn()
			.getResponse()
			.getContentAsString(), "$.id");
		mvc.perform(post("/api/v1/companies/{id}/contacts", company).with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"firstName\": \"Lucía\", \"lastName\": \"Turiel\", \"email\": \"lucia@turia.test\"}"));
		List<String> stages = JsonPath.read(mvc.perform(get("/api/v1/settings/opportunity-stages")
			.with(userOf(TENANT_A))).andReturn().getResponse().getContentAsString(), "$.items[*].id");
		mvc.perform(post("/api/v1/opportunities").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"title": "Prensas para Turia", "companyId": "%s", "amount": {"amount": "1000", "currency": "EUR"},
					 "expectedCloseDate": "2026-12-20", "ownerId": "user-ana", "stageId": "%s"}"""
				.formatted(company, stages.getFirst())));
	}

	@Test
	void findsCompaniesContactsAndOpportunitiesInThatOrder() throws Exception {
		mvc.perform(get("/api/v1/search").param("q", "turi").with(userOf(TENANT_A)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[*].kind").value(contains("company", "contact", "opportunity")))
			.andExpect(jsonPath("$.items[0].title").value("Cerámicas del Turia S.L."))
			.andExpect(jsonPath("$.items[0].detail").value("B46000006"))
			.andExpect(jsonPath("$.items[1].title").value("Lucía Turiel"))
			.andExpect(jsonPath("$.items[1].companyId").value(company))
			.andExpect(jsonPath("$.items[2].title").value("Prensas para Turia"))
			.andExpect(jsonPath("$.items[2].detail").value("Cerámicas del Turia S.L."));
	}

	@Test
	void leavesOutWhatTheUserCannotSeeAndOtherTenants() throws Exception {
		UUID erpOnly = UUID.fromString("44444444-4444-4444-4444-444444444444");
		provisioning.provisionData(erpOnly, "Solo ERP", null, Set.of(BusinessModule.INVOICING));
		mvc.perform(get("/api/v1/search").param("q", "turi").with(userOf(erpOnly)))
			.andExpect(jsonPath("$.items", hasSize(0)));
		mvc.perform(get("/api/v1/search").param("q", "turi").with(userOf(TENANT_B, "bruno")))
			.andExpect(jsonPath("$.items", hasSize(0)));
		mvc.perform(get("/api/v1/search").param("q", "t").with(userOf(TENANT_A)))
			.andExpect(status().isBadRequest());
	}

}
