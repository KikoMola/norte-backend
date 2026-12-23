package com.norte.catalog.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.norte.support.ApiTest;
import org.junit.jupiter.api.Test;

/** Familias, tarifas y precio por cliente (paso 3.2). */
class PriceListsApiTests extends ApiTest {

	@Test
	void familiesAreReplacedAsAListAndThoseInUseStay() throws Exception {
		String ceramics = family("Cerámica");
		String tile = product("AZU-1", "product", "20");
		putAs("/products/" + tile, productIn(ceramics), "\"0\"").andExpect(status().isOk())
			.andExpect(jsonPath("$.familyId").value(ceramics));

		var listed = getAs("/product-families");
		listed.andExpect(jsonPath("$.items[0].productCount").value(1));
		putAs("/product-families", "{\"items\": []}", etag(listed)).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("product_family.in_use"));
		putAs("/product-families", "{\"items\": [{\"id\": \"%s\", \"name\": \"Azulejo\"}, {\"name\": \"azulejo\"}]}"
			.formatted(ceramics), etag(listed)).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("product_family.name.duplicate"));
		putAs("/product-families", "{\"items\": [{\"name\": \"Pasta\"}, {\"id\": \"%s\", \"name\": \"Azulejo\"}]}"
			.formatted(ceramics), etag(listed)).andExpect(status().isOk())
			.andExpect(jsonPath("$.items[*].name").value(contains("Azulejo", "Pasta")));
		putAs("/product-families", "{\"items\": []}", etag(listed)).andExpect(status().isPreconditionFailed());
	}

	@Test
	void aCustomerPaysThePriceOfItsList() throws Exception {
		String ceramics = family("Cerámica");
		String tile = product("AZU-1", "product", "20");
		String grout = product("PAS-1", "product", "8.125");
		putAs("/products/" + tile, productIn(ceramics), "\"0\"").andExpect(status().isOk());
		String customer = customer();

		String wholesale = id(postAs("/price-lists", """
				{"name": "Mayoristas", "discount": "5", "customerIds": ["%s"],
				 "rules": [{"familyId": "%s", "discount": "12.5"}]}""".formatted(customer, ceramics))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.customers[0].name").value("Distribuciones Turia S.L.")));

		getAs("/products/" + tile + "/price?customerId=" + customer)
			.andExpect(jsonPath("$.unitPrice.amount").value("20.00"))
			.andExpect(jsonPath("$.discount").value("12.5"))
			.andExpect(jsonPath("$.priceListName").value("Mayoristas"));
		getAs("/products/" + grout + "/price?customerId=" + customer)
			.andExpect(jsonPath("$.unitPrice.amount").value("8.125"))
			.andExpect(jsonPath("$.discount").value("5"));
		getAs("/products/" + tile + "/price").andExpect(jsonPath("$.discount").doesNotExist())
			.andExpect(jsonPath("$.priceListId").doesNotExist());

		// Otra tarifa se lleva al cliente: solo puede tener una.
		postAs("/price-lists", """
				{"name": "Obra pública", "customerIds": ["%s"],
				 "rules": [{"productId": "%s", "unitPrice": %s}]}""".formatted(customer, tile, money("15.9")))
			.andExpect(status().isCreated());
		getAs("/products/" + tile + "/price?customerId=" + customer)
			.andExpect(jsonPath("$.unitPrice.amount").value("15.90"));
		getAs("/price-lists").andExpect(jsonPath("$.items[*].name").value(contains("Mayoristas", "Obra pública")))
			.andExpect(jsonPath("$.items[*].customerCount").value(contains(0, 1)))
			.andExpect(jsonPath("$.items[*].ruleCount").value(contains(1, 1)));

		mvc.perform(delete(API + "/price-lists/" + wholesale).with(userOf(TENANT_A))).andExpect(status().isNoContent());
		getAs("/price-lists/" + wholesale).andExpect(status().isNotFound());
	}

	@Test
	void invalidRulesAre422() throws Exception {
		String tile = product("AZU-1", "product", "20");
		postAs("/price-lists", """
				{"name": "Mal", "customerIds": ["%s"], "rules": [
				  {"productId": "%s", "discount": "1"}, {"productId": "%s", "discount": "2"}, {"discount": "3"}]}"""
			.formatted(TENANT_A, tile, tile)).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].code").value(contains("price_list.rule.duplicate", "price_list.rule.target",
					"invoice.customer.invalid")));
	}

	@Test
	void anotherTenantSeesNothing() throws Exception {
		family("Cerámica");
		String list = id(postAs("/price-lists", "{\"name\": \"Mayoristas\", \"rules\": [], \"customerIds\": []}"));
		getAsOther("/product-families").andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/price-lists").andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/price-lists/" + list).andExpect(status().isNotFound());
	}

	private String family(String name) throws Exception {
		return read(putAs("/product-families", "{\"items\": [{\"name\": \"" + name + "\"}]}",
				etag(getAs("/product-families"))), "$.items[0].id");
	}

	private String productIn(String family) throws Exception {
		return """
				{"kind": "product", "reference": "AZU-1", "name": "Azulejo", "unit": "unit", "familyId": "%s",
				 "unitPrice": %s, "taxTypeId": "%s"}""".formatted(family, money("20"), vat());
	}

}
