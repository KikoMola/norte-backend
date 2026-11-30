package com.norte.catalog.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.norte.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Catálogo de productos y servicios (paso 1.11). */
class ProductsApiTests extends IntegrationTest {

	private static final String PATH = "/api/v1/products";

	private String vatGeneral;

	@BeforeEach
	void findTheTenantVat() throws Exception {
		vatGeneral = taxTypeId(TENANT_A, "IVA general");
	}

	@Test
	void createsAProductWithItsReferenceInUppercase() throws Exception {
		mvc.perform(create(product(" srv-mant-01 ", "Mantenimiento mensual", "service", "month", "120.50")))
			.andExpect(status().isCreated())
			.andExpect(header().exists("Location"))
			.andExpect(header().string("ETag", "\"0\""))
			.andExpect(jsonPath("$.reference").value("SRV-MANT-01"))
			.andExpect(jsonPath("$.unitPrice.amount").value("120.50"))
			.andExpect(jsonPath("$.taxTypeId").value(vatGeneral))
			.andExpect(jsonPath("$.archived").value(false));
	}

	@Test
	void listsByNameSearchesAndHidesTheArchived() throws Exception {
		mvc.perform(create(product("TOR-08", "Tornillo de 8 mm", "product", "unit", "0.12")));
		mvc.perform(create(product("HOR-01", "Hora de taller", "service", "hour", "45")));
		String archived = id(mvc.perform(create(product("VIE-01", "Viejo", "product", "unit", "1")))
			.andReturn()
			.getResponse()
			.getContentAsString());
		mvc.perform(put(PATH + "/" + archived).with(editor())
			.header("If-Match", "\"0\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content(product("VIE-01", "Viejo", "product", "unit", "1").replace("}", ", \"archived\": true}")))
			.andExpect(status().isOk());

		mvc.perform(get(PATH).with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].name").value(contains("Hora de taller", "Tornillo de 8 mm")));
		mvc.perform(get(PATH).param("status", "all").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items", hasSize(3)));
		mvc.perform(get(PATH).param("q", "tor-0").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].reference").value(contains("TOR-08")));
		mvc.perform(get(PATH).param("q", "TALLER").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].reference").value(contains("HOR-01")));
	}

	@Test
	void pagesWithAnOpaqueCursor() throws Exception {
		for (int i = 0; i < 3; i++) {
			mvc.perform(create(product("REF-" + i, "Producto " + i, "product", "unit", "1")));
		}
		String first = mvc.perform(get(PATH).param("limit", "2").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items", hasSize(2)))
			.andExpect(jsonPath("$.pageInfo.hasNext").value(true))
			.andReturn()
			.getResponse()
			.getContentAsString();
		String cursor = JsonPath.read(first, "$.pageInfo.nextCursor");
		mvc.perform(get(PATH).param("limit", "2").param("cursor", cursor).with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items[*].name").value(contains("Producto 2")))
			.andExpect(jsonPath("$.pageInfo.hasNext").value(false));
		mvc.perform(get(PATH).param("cursor", "no-es-un-cursor").with(userOf(TENANT_A)))
			.andExpect(status().isBadRequest());
		mvc.perform(get(PATH).param("status", "borrados").with(userOf(TENANT_A))).andExpect(status().isBadRequest());
	}

	@Test
	void theReferenceIsUniqueInTheTenantButNotAcrossTenants() throws Exception {
		mvc.perform(create(product("TOR-08", "Tornillo", "product", "unit", "1"))).andExpect(status().isCreated());
		mvc.perform(create(product("tor-08", "Otro", "product", "unit", "1")))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("product.reference.duplicate"));

		String otherVat = taxTypeId(TENANT_B, "IVA general");
		mvc.perform(post(PATH).with(userOf(TENANT_B, "bruno"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(product("TOR-08", "Tornillo", "product", "unit", "1").replace(vatGeneral, otherVat)))
			.andExpect(status().isCreated());
	}

	@Test
	void invalidProductsAre422WithEveryFieldMarked() throws Exception {
		String withholding = taxTypeId(TENANT_A, "IRPF profesionales");
		mvc.perform(create("""
				{"kind": "product", "reference": " ", "name": " ", "unit": "unit",
				 "unitPrice": {"amount": "-1", "currency": "EUR"}, "taxTypeId": "%s"}""".formatted(withholding)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].field").value(containsInAnyOrder("reference", "name", "unitPrice", "taxTypeId")))
			.andExpect(jsonPath("$.errors[?(@.field == 'taxTypeId')].code").value(contains("product.tax_type.invalid")));
	}

	@Test
	void anotherTenantNeitherSeesNorUsesThem() throws Exception {
		String id = id(mvc.perform(create(product("TOR-08", "Tornillo", "product", "unit", "1")))
			.andReturn()
			.getResponse()
			.getContentAsString());

		mvc.perform(get(PATH + "/" + id).with(userOf(TENANT_B, "bruno"))).andExpect(status().isNotFound());
		mvc.perform(get(PATH).with(userOf(TENANT_B, "bruno"))).andExpect(jsonPath("$.items", hasSize(0)));
		// El IVA de otro tenant no vale.
		mvc.perform(post(PATH).with(userOf(TENANT_B, "bruno"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(product("X-1", "X", "product", "unit", "1")))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("taxTypeId"));
	}

	@Test
	void updatesWithIfMatchAndKeepsTheHistory() throws Exception {
		String id = id(mvc.perform(create(product("TOR-08", "Tornillo", "product", "unit", "1")))
			.andReturn()
			.getResponse()
			.getContentAsString());
		mvc.perform(put(PATH + "/" + id).with(editor())
			.header("If-Match", "\"0\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content(product("TOR-08", "Tornillo de 8 mm", "product", "unit", "0.15")))
			.andExpect(status().isOk())
			.andExpect(header().string("ETag", "\"1\""));
		mvc.perform(put(PATH + "/" + id).with(editor())
			.header("If-Match", "\"0\"")
			.contentType(MediaType.APPLICATION_JSON)
			.content(product("TOR-08", "Otra cosa", "product", "unit", "1")))
			.andExpect(status().isPreconditionFailed());

		mvc.perform(get(PATH + "/" + id + "/history").with(userOf(TENANT_A)))
			.andExpect(jsonPath("$.items", hasSize(2)))
			.andExpect(jsonPath("$.items[0].changes[*].field").value(contains("name", "unitPrice")));
	}

	@Test
	void changingTheCatalogNeedsProductEdit() throws Exception {
		mvc.perform(post(PATH).with(userOf(TENANT_A, "pepe", "guest"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(product("X-1", "X", "product", "unit", "1"))).andExpect(status().isForbidden());
		mvc.perform(get(PATH).with(userOf(TENANT_A, "pepe", "guest"))).andExpect(status().isForbidden());
	}

	private String product(String reference, String name, String kind, String unit, String price) {
		return """
				{"kind": "%s", "reference": "%s", "name": "%s", "unit": "%s",
				 "unitPrice": {"amount": "%s", "currency": "EUR"}, "taxTypeId": "%s"}"""
			.formatted(kind, reference, name, unit, price, vatGeneral);
	}

	private MockHttpServletRequestBuilder create(String body) {
		return post(PATH).with(editor()).contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private static org.springframework.test.web.servlet.request.RequestPostProcessor editor() {
		return userOf(TENANT_A);
	}

	private String taxTypeId(UUID tenant, String name) throws Exception {
		String body = mvc.perform(get("/api/v1/settings/tax-types").with(userOf(tenant, "ana")))
			.andReturn()
			.getResponse()
			.getContentAsString();
		List<String> ids = JsonPath.read(body, "$.items[?(@.name == '" + name + "')].id");
		return ids.getFirst();
	}

	private static String id(String body) {
		return JsonPath.read(body, "$.id");
	}

}
