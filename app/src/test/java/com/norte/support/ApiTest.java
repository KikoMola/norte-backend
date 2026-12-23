package com.norte.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.List;

import com.jayway.jsonpath.JsonPath;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** Atajos de los tests de API de los hitos 3 en adelante: peticiones JSON de ana y los datos que casi todos necesitan. */
public abstract class ApiTest extends IntegrationTest {

	protected static final String API = "/api/v1";

	protected ResultActions getAs(String path) throws Exception {
		return mvc.perform(get(API + path).with(userOf(TENANT_A)));
	}

	protected ResultActions postAs(String path, String body) throws Exception {
		return mvc.perform(post(API + path).with(userOf(TENANT_A)).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	/** Un POST de acción, sin cuerpo y con la versión que se ha visto. */
	protected ResultActions actAs(String path, long version) throws Exception {
		return mvc.perform(post(API + path).with(userOf(TENANT_A)).header("If-Match", "\"" + version + "\""));
	}

	protected ResultActions putAs(String path, String body, String ifMatch) throws Exception {
		return mvc.perform(put(API + path).with(userOf(TENANT_A))
			.header("If-Match", ifMatch)
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	protected ResultActions getAsOther(String path) throws Exception {
		return mvc.perform(get(API + path).with(userOf(TENANT_B, "bruno")));
	}

	protected static String body(ResultActions result) throws Exception {
		return result.andReturn().getResponse().getContentAsString();
	}

	protected static <T> T read(ResultActions result, String path) throws Exception {
		return JsonPath.read(body(result), path);
	}

	protected static String id(ResultActions result) throws Exception {
		return read(result, "$.id");
	}

	protected static String etag(ResultActions result) {
		return result.andReturn().getResponse().getHeader("ETag");
	}

	/** Cliente con dirección y correo. */
	protected String customer() throws Exception {
		return id(postAs("/companies", """
				{"name": "Distribuciones Turia S.L.", "taxId": "B46000006", "email": "pagos@turia.test",
				 "address": {"line1": "Calle Colón 1", "postalCode": "46004", "city": "Valencia", "country": "ES"}}"""));
	}

	/** Proveedor, y no cliente. */
	protected String supplier() throws Exception {
		return id(postAs("/companies", """
				{"name": "Arcillas del Norte S.A.", "taxId": "A50000009", "email": "ventas@arcillas.test",
				 "isCustomer": false, "isSupplier": true}"""));
	}

	protected String product(String reference, String kind, String price) throws Exception {
		return id(postAs("/products", """
				{"kind": "%s", "reference": "%s", "name": "Producto %s", "unit": "unit",
				 "unitPrice": {"amount": "%s", "currency": "EUR"}, "taxTypeId": "%s"}"""
			.formatted(kind, reference, reference, price, vat())));
	}

	/** El tipo «IVA general», al 21 %. */
	protected String vat() throws Exception {
		List<String> ids = read(getAs("/settings/tax-types"), "$.items[?(@.name == 'IVA general')].id");
		return ids.getFirst();
	}

	/** Línea de documento al 21 %; {@code productId} puede ser {@code null}. */
	protected String line(String productId, String quantity, String price) throws Exception {
		return """
				{"productId": %s, "description": "Línea", "quantity": "%s", "unit": "unit",
				 "unitPrice": {"amount": "%s", "currency": "EUR"}, "taxTypeId": "%s"}"""
			.formatted(productId == null ? "null" : "\"" + productId + "\"", quantity, price, vat());
	}

	/** Factura emitida de una línea al 21 %. */
	protected String issuedInvoice(String customer, String base) throws Exception {
		String id = id(postAs("/invoices", """
				{"customerId": "%s", "issueDate": "2026-11-02", "lines": [%s]}""".formatted(customer, line(null, "1", base))));
		actAs("/invoices/" + id + "/issue", 0);
		return id;
	}

	/** Factura de proveedor registrada de una línea al 21 %. */
	protected String registeredBill(String base) throws Exception {
		String id = id(postAs("/supplier-invoices", """
				{"supplierId": "%s", "supplierNumber": "A-77", "issueDate": "2026-11-05", "lines": [%s]}"""
			.formatted(supplier(), line(null, "1", base))));
		actAs("/supplier-invoices/" + id + "/register", 0);
		return id;
	}

	protected static String money(String amount) {
		return "{\"amount\": \"" + amount + "\", \"currency\": \"EUR\"}";
	}

}
