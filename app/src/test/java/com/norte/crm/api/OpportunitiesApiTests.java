package com.norte.crm.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.norte.crm.OpportunityLost;
import com.norte.crm.OpportunityWon;
import com.norte.shared.domain.access.BusinessModule;
import com.norte.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Oportunidades, embudo y etapas (paso 2.5). */
@RecordApplicationEvents
class OpportunitiesApiTests extends IntegrationTest {

	private static final String PATH = "/api/v1/opportunities";

	private static final String STAGES = "/api/v1/settings/opportunity-stages";

	private static final String ANA = "user-ana";

	@Autowired
	ApplicationEvents events;

	private String company;

	private String contact;

	private List<String> stages;

	@BeforeEach
	void createCompanyAndReadStages() throws Exception {
		company = id(mvc.perform(post("/api/v1/companies").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Cerámicas del Turia S.L.\",\"taxId\":\"B46000006\"}")));
		contact = id(mvc.perform(post("/api/v1/companies/{id}/contacts", company).with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"firstName\": \"Lucía\", \"lastName\": \"Serrano\"}")));
		stages = JsonPath.read(mvc.perform(get(STAGES).with(userOf(TENANT_A)))
			.andReturn()
			.getResponse()
			.getContentAsString(), "$.items[*].id");
	}

	@Test
	void tenantsStartWithFourStages() throws Exception {
		mvc.perform(get(STAGES).with(userOf(TENANT_A)))
			.andExpect(header().exists("ETag"))
			.andExpect(jsonPath("$.items[*].name")
				.value(contains("Calificación", "Propuesta enviada", "Negociación", "Pendiente de firma")))
			.andExpect(jsonPath("$.items[*].probability").value(contains(10, 30, 60, 80)))
			.andExpect(jsonPath("$.items[0].openCount").value(0));
	}

	@Test
	void createsAnOpportunityWithTheProbabilityOfItsStage() throws Exception {
		mvc.perform(create(opportunity("Renovación de prensas", "18400", stages.get(2), null)))
			.andExpect(status().isCreated())
			.andExpect(header().exists("Location"))
			.andExpect(header().string("ETag", "\"0\""))
			.andExpect(jsonPath("$.companyName").value("Cerámicas del Turia S.L."))
			.andExpect(jsonPath("$.contactName").value("Lucía Serrano"))
			.andExpect(jsonPath("$.stageName").value("Negociación"))
			.andExpect(jsonPath("$.probability").value(60))
			.andExpect(jsonPath("$.amount.amount").value("18400.00"))
			.andExpect(jsonPath("$.weightedAmount.amount").value("11040.00"))
			.andExpect(jsonPath("$.ownerId").value(ANA))
			.andExpect(jsonPath("$.ownerName").value("ana"))
			.andExpect(jsonPath("$.status").value("open"))
			.andExpect(jsonPath("$.version").value(0));

		mvc.perform(create(opportunity("Con su probabilidad", "1000", stages.get(0), 45)))
			.andExpect(jsonPath("$.probability").value(45));
	}

	@Test
	void reportsEveryInvalidFieldAtOnce() throws Exception {
		String other = id(mvc.perform(post("/api/v1/companies").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\":\"Acme\",\"taxId\":\"B12345674\"}")));
		String body = """
				{"title": " ", "companyId": "%s", "contactId": "%s", "amount": {"amount": "-1", "currency": "EUR"},
				 "probability": null, "expectedCloseDate": "2026-12-20", "ownerId": "user-nadie", "stageId": "%s"}"""
			.formatted(other, contact, UUID.randomUUID());
		mvc.perform(create(body))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].field")
				.value(contains("title", "contactId", "amount", "ownerId", "stageId")));
		// Los límites del contrato se comprueban antes.
		mvc.perform(create(opportunity("Fuera de rango", "1", stages.get(0), 120)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].field").value(contains("probability")));
	}

	@Test
	void anotherTenantNeitherSeesNorUsesIt() throws Exception {
		String id = id(mvc.perform(create(opportunity("Línea de envasado", "12600", stages.get(0), null))));

		mvc.perform(get(PATH + "/" + id).with(userOf(TENANT_B, "bruno"))).andExpect(status().isNotFound());
		mvc.perform(get(PATH).with(userOf(TENANT_B, "bruno"))).andExpect(jsonPath("$.items", hasSize(0)));
		mvc.perform(post(PATH).with(userOf(TENANT_B, "bruno"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(opportunity("Ajena", "1", stages.get(0), null).replace(ANA, "user-bruno")))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].field").value(contains("companyId", "stageId")));
	}

	@Test
	void movesThroughTheFunnelAndIsWon() throws Exception {
		String id = id(mvc.perform(create(opportunity("Grúa puente", "21500", stages.get(0), null))));

		mvc.perform(action(id, "move", "\"0\"", "{\"stageId\": \"" + stages.get(3) + "\"}"))
			.andExpect(status().isOk())
			.andExpect(header().string("ETag", "\"1\""))
			.andExpect(jsonPath("$.stageName").value("Pendiente de firma"))
			.andExpect(jsonPath("$.probability").value(80));
		mvc.perform(action(id, "move", "\"0\"", "{\"stageId\": \"" + stages.get(1) + "\"}"))
			.andExpect(status().isPreconditionFailed());

		mvc.perform(action(id, "win", "\"1\"", "{\"note\": \"Firmado\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("won"))
			.andExpect(jsonPath("$.probability").value(100))
			.andExpect(jsonPath("$.closeNote").value("Firmado"))
			.andExpect(jsonPath("$.closedAt").exists());
		assertThat(events.stream(OpportunityWon.class))
			.singleElement()
			.satisfies(won -> assertThat(won.opportunityId()).hasToString(id))
			.satisfies(won -> assertThat(won.tenantId()).isEqualTo(TENANT_A));

		mvc.perform(put(PATH + "/" + id).with(userOf(TENANT_A))
			.header("If-Match", "\"2\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content(opportunity("Cambiada", "1", stages.get(0), null)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("opportunity.closed"));
		mvc.perform(action(id, "lose", "\"2\"", "{\"reason\": \"price\"}"))
			.andExpect(status().isConflict());
	}

	@Test
	void isLostWithAReasonAndReopenedInTheSameStage() throws Exception {
		String id = id(mvc.perform(create(opportunity("Cámaras frigoríficas", "8750", stages.get(1), null))));

		mvc.perform(action(id, "lose", "\"0\"", "{\"reason\": \"porque sí\"}")).andExpect(status().isBadRequest());
		mvc.perform(action(id, "lose", "\"0\"", "{\"reason\": \"competitor\", \"note\": \"Más barato\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("lost"))
			.andExpect(jsonPath("$.lossReason").value("competitor"))
			.andExpect(jsonPath("$.probability").value(0));
		assertThat(events.stream(OpportunityLost.class)).singleElement()
			.satisfies(lost -> assertThat(lost.reason()).isEqualTo("competitor"));

		mvc.perform(action(id, "reopen", "\"1\"", null))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("open"))
			.andExpect(jsonPath("$.stageName").value("Propuesta enviada"))
			.andExpect(jsonPath("$.probability").value(30))
			.andExpect(jsonPath("$.lossReason").doesNotExist());
		mvc.perform(action(id, "reopen", "\"2\"", null)).andExpect(status().isConflict());

		mvc.perform(get(PATH + "/" + id + "/history").with(userOf(TENANT_A)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items", hasSize(3)));
	}

	@Test
	void listsByCloseDateFiltersAndPages() throws Exception {
		mvc.perform(create(opportunity("B tercera", "100", stages.get(0), null).replace("2026-12-20", "2027-02-01")));
		mvc.perform(create(opportunity("A primera", "100", stages.get(1), null).replace("2026-12-20", "2026-12-01")));
		String won = id(mvc.perform(create(opportunity("C ganada", "100", stages.get(1), null))));
		mvc.perform(action(won, "win", "\"0\"", "{}"));

		String first = mvc.perform(get(PATH).param("limit", "1").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].title").value(contains("A primera")))
			.andExpect(jsonPath("$.pageInfo.hasNext").value(true))
			.andReturn()
			.getResponse()
			.getContentAsString();
		mvc.perform(get(PATH).param("cursor", JsonPath.<String>read(first, "$.pageInfo.nextCursor"))
			.with(userOf(TENANT_A))).andExpect(jsonPath("$.items[*].title").value(contains("B tercera")));
		mvc.perform(get(PATH).param("status", "won").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].title").value(contains("C ganada")));
		mvc.perform(get(PATH).param("stageId", stages.get(0)).with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].title").value(contains("B tercera")));
		mvc.perform(get(PATH).param("q", "turia").param("status", "all").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items", hasSize(3)));
		mvc.perform(get(PATH).param("q", "PRIMERA").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].title").value(contains("A primera")));
		mvc.perform(get(PATH).param("companyId", company).param("ownerId", ANA).with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items", hasSize(2)));
		mvc.perform(get(PATH).param("cursor", "no-es-un-cursor").with(userOf(TENANT_A)))
			.andExpect(status().isBadRequest());
	}

	@Test
	void summarisesTheFunnelWeightedByProbability() throws Exception {
		mvc.perform(create(opportunity("Uno", "1000.00", stages.get(0), null)));
		mvc.perform(create(opportunity("Dos", "333.33", stages.get(0), 15)));
		mvc.perform(create(opportunity("Tres", "2000", stages.get(2), null)));
		String won = id(mvc.perform(create(opportunity("Ganada", "500", stages.get(3), null))));
		mvc.perform(action(won, "win", "\"0\"", "{}"));

		mvc.perform(get(PATH + "/summary").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.stages", hasSize(4)))
			.andExpect(jsonPath("$.stages[0].count").value(2))
			.andExpect(jsonPath("$.stages[0].amount.amount").value("1333.33"))
			// 1000 × 10 % + 333,33 × 15 % = 100 + 49,9995: se redondea una sola vez.
			.andExpect(jsonPath("$.stages[0].weightedAmount.amount").value("150.00"))
			.andExpect(jsonPath("$.stages[1].count").value(0))
			.andExpect(jsonPath("$.open.count").value(3))
			.andExpect(jsonPath("$.open.amount.amount").value("3333.33"))
			.andExpect(jsonPath("$.open.weightedAmount.amount").value("1350.00"))
			.andExpect(jsonPath("$.wonThisMonth.count").value(1))
			.andExpect(jsonPath("$.wonThisMonth.amount.amount").value("500.00"))
			.andExpect(jsonPath("$.lostThisMonth.count").value(0));
		mvc.perform(get(PATH + "/summary").param("ownerId", "user-otro").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.open.count").value(0));
	}

	@Test
	void stagesAreRenamedReorderedAddedAndRemoved() throws Exception {
		String etag = mvc.perform(get(STAGES).with(userOf(TENANT_A))).andReturn().getResponse().getHeader("ETag");
		String open = id(mvc.perform(create(opportunity("Abierta", "10", stages.get(1), null))));
		String closed = id(mvc.perform(create(opportunity("Cerrada", "10", stages.get(2), null))));
		mvc.perform(action(closed, "lose", "\"0\"", "{\"reason\": \"timing\"}"));

		String withoutTheSecond = """
				{"items": [{"id": "%s", "name": "Contacto inicial", "probability": 5},
				           {"id": "%s", "name": "Negociación", "probability": 60},
				           {"id": "%s", "name": "Pendiente de firma", "probability": 80}]}"""
			.formatted(stages.get(0), stages.get(2), stages.get(3));
		mvc.perform(put(STAGES).with(admin()).header("If-Match", etag)
			.contentType(MediaType.APPLICATION_JSON)
			.content(withoutTheSecond))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("opportunity_stage.in_use"));

		mvc.perform(action(open, "move", "\"0\"", "{\"stageId\": \"" + stages.get(0) + "\"}"));
		String reordered = """
				{"items": [{"id": "%s", "name": "Contacto inicial", "probability": 5},
				           {"name": "Demostración", "probability": 40},
				           {"id": "%s", "name": "Pendiente de firma", "probability": 80},
				           {"id": "%s", "name": "Negociación", "probability": 60}]}"""
			.formatted(stages.get(0), stages.get(3), stages.get(2));
		mvc.perform(put(STAGES).with(admin()).header("If-Match", etag)
			.contentType(MediaType.APPLICATION_JSON)
			.content(reordered))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[*].name")
				.value(contains("Contacto inicial", "Demostración", "Pendiente de firma", "Negociación")))
			.andExpect(jsonPath("$.items[0].openCount").value(1));
		// La quitada sin abiertas deja sus cerradas en la anterior que queda.
		mvc.perform(get(PATH + "/" + closed).with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.stageName").value("Negociación"));
		mvc.perform(put(STAGES).with(admin()).header("If-Match", etag)
			.contentType(MediaType.APPLICATION_JSON)
			.content(reordered)).andExpect(status().isPreconditionFailed());
		mvc.perform(put(STAGES).with(userOf(TENANT_A)).header("If-Match", etag)
			.contentType(MediaType.APPLICATION_JSON)
			.content(reordered)).andExpect(status().isForbidden());
	}

	@Test
	void stageListsAreValidated() throws Exception {
		String etag = mvc.perform(get(STAGES).with(userOf(TENANT_A))).andReturn().getResponse().getHeader("ETag");
		mvc.perform(put(STAGES).with(admin()).header("If-Match", etag)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"items": [{"name": "Una", "probability": 10}, {"name": "una", "probability": 100},
					           {"id": "%s", "name": "Otra", "probability": 5}]}""".formatted(UUID.randomUUID())))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].field")
				.value(contains("items[1].name", "items[2].id")));
	}

	@Test
	void needsTheCrmModuleAndItsPermissions() throws Exception {
		UUID erpOnly = UUID.fromString("33333333-3333-3333-3333-333333333333");
		provisioning.provisionData(erpOnly, "Solo ERP", null, Set.of(BusinessModule.INVOICING));
		mvc.perform(get(PATH).with(userOf(erpOnly)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("module.disabled"));
		mvc.perform(get(STAGES).with(userOf(erpOnly))).andExpect(status().isForbidden());
		mvc.perform(get(PATH).with(userOf(TENANT_A, "pepe", "guest"))).andExpect(status().isForbidden());
	}

	@Test
	void usersAppearOnceTheyHaveSignedIn() throws Exception {
		mvc.perform(get("/api/v1/me").with(userOf(TENANT_A, "marta")));
		mvc.perform(get("/api/v1/users").with(userOf(TENANT_A, "ana")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items[*].id").value(contains("user-ana", "user-marta")));
		mvc.perform(get("/api/v1/users").with(userOf(TENANT_B, "bruno")))
			.andExpect(jsonPath("$.items[*].id").value(contains("user-bruno")));
	}

	private String opportunity(String title, String amount, String stageId, Integer probability) {
		return """
				{"title": "%s", "companyId": "%s", "contactId": "%s", "amount": {"amount": "%s", "currency": "EUR"},
				 "probability": %s, "expectedCloseDate": "2026-12-20", "ownerId": "%s", "stageId": "%s"}"""
			.formatted(title, company, contact, amount, probability, ANA, stageId);
	}

	private MockHttpServletRequestBuilder create(String body) {
		return post(PATH).with(userOf(TENANT_A)).contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private MockHttpServletRequestBuilder action(String id, String action, String etag, String body) {
		var request = post(PATH + "/" + id + "/" + action).with(userOf(TENANT_A)).header("If-Match", etag);
		return body == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private static org.springframework.test.web.servlet.request.RequestPostProcessor admin() {
		return userOf(TENANT_A, "ana", "admin", "user");
	}

	private static String id(ResultActions result) throws Exception {
		return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
	}

}
