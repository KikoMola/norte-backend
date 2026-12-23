package com.norte.sales.api;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.norte.support.ApiTest;
import org.junit.jupiter.api.Test;

/** Pedidos, albaranes y factura desde el pedido (pasos 3.4 a 3.6). */
class SalesOrdersApiTests extends ApiTest {

	@Test
	void deliveringInPartsAndInvoicingWhatWasDelivered() throws Exception {
		String tile = product("AZU-1", "product", "20");
		var created = postAs("/sales-orders", order(customer(), line(tile, "10", "20") + "," + line(null, "1", "50")));
		created.andExpect(status().isCreated())
			.andExpect(jsonPath("$.number").value("PV2026-00001"))
			.andExpect(jsonPath("$.deliveryStatus").value("pending"))
			.andExpect(jsonPath("$.invoiceable").value(true));
		String id = id(created);
		String tileLine = read(created, "$.lines[0].id");

		postAs("/sales-orders/" + id + "/delivery-notes", delivery(tileLine, "10.5"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("order_line.exceeds"));
		var note = postAs("/sales-orders/" + id + "/delivery-notes", delivery(tileLine, "4"));
		note.andExpect(status().isCreated())
			.andExpect(jsonPath("$.number").value("A2026-00001"))
			.andExpect(jsonPath("$.address.city").value("Valencia"))
			.andExpect(jsonPath("$.lines[0].quantity").value("4"));
		getAs("/delivery-notes/" + id(note) + "/pdf").andExpect(status().isOk());

		// Entregado 4 × 20 más el servicio de 50.
		var invoiced = postAs("/sales-orders/" + id + "/invoice", "");
		invoiced.andExpect(status().isCreated());
		String invoice = read(invoiced, "$.invoiceId");
		getAs("/invoices/" + invoice).andExpect(jsonPath("$.status").value("draft"))
			.andExpect(jsonPath("$.totals.base.amount").value("130.00"))
			.andExpect(jsonPath("$.notes").value("Pedido PV2026-00001"));
		getAs("/sales-orders/" + id).andExpect(jsonPath("$.deliveryStatus").value("partial"))
			.andExpect(jsonPath("$.invoicingStatus").value("partial"))
			.andExpect(jsonPath("$.invoiceable").value(false))
			.andExpect(jsonPath("$.invoices[0].id").value(invoice))
			.andExpect(jsonPath("$.deliveryNotes", hasSize(1)));
		postAs("/sales-orders/" + id + "/invoice", "").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("sales_order.nothing_to_invoice"));
		postAs("/delivery-notes/" + id(note) + "/void", "").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("delivery_note.invoiced"));

		// Al borrar el borrador, lo facturado vuelve a estar pendiente y el albarán ya se puede anular.
		mvc.perform(delete(API + "/invoices/" + invoice).with(userOf(TENANT_A))).andExpect(status().isNoContent());
		getAs("/sales-orders/" + id).andExpect(jsonPath("$.invoicingStatus").value("pending"))
			.andExpect(jsonPath("$.invoices", hasSize(0)));
		postAs("/delivery-notes/" + id(note) + "/void", "").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("voided"));
		getAs("/sales-orders/" + id).andExpect(jsonPath("$.deliveryStatus").value("pending"))
			.andExpect(jsonPath("$.lines[0].deliveredQuantity").value("0"));
	}

	@Test
	void anOrderInProgressCannotBeChangedAndFiltersFollowItsState() throws Exception {
		String customer = customer();
		String tile = product("AZU-1", "product", "20");
		var created = postAs("/sales-orders", order(customer, line(tile, "1", "20")));
		String id = id(created);
		String line = read(created, "$.lines[0].id");

		getAs("/sales-orders?status=to_deliver").andExpect(jsonPath("$.items", hasSize(1)));
		getAs("/sales-orders?status=to_invoice").andExpect(jsonPath("$.items", hasSize(0)));
		postAs("/sales-orders/" + id + "/delivery-notes", delivery(line, "1")).andExpect(status().isCreated());
		getAs("/sales-orders?status=to_deliver").andExpect(jsonPath("$.items", hasSize(0)));
		getAs("/sales-orders?status=to_invoice").andExpect(jsonPath("$.items", hasSize(1)));
		putAs("/sales-orders/" + id, order(customer, line(tile, "2", "20")), "\"1\"").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("sales_order.in_progress"));
		postAs("/sales-orders/" + id + "/invoice", "").andExpect(status().isCreated());
		getAs("/sales-orders").andExpect(jsonPath("$.items", hasSize(0)));
		getAs("/sales-orders?status=completed").andExpect(jsonPath("$.items[0].status").value("completed"));

		String other = id(postAs("/sales-orders", order(customer, line(tile, "1", "20"))));
		actAs("/sales-orders/" + other + "/cancel", 0).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("cancelled"));
		postAs("/sales-orders/" + other + "/invoice", "").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("sales_order.cancelled"));
	}

	@Test
	void invoicingNeedsTheInvoicingModule() throws Exception {
		String id = id(postAs("/sales-orders", order(customer(), line(null, "1", "20"))));
		database.asTenant(TENANT_A)
			.update("delete from shared.tenant_module where tenant_id = ? and module = 'invoicing'", TENANT_A);

		postAs("/sales-orders/" + id + "/invoice", "").andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("module.disabled"));
	}

	@Test
	void anotherTenantSeesNothing() throws Exception {
		var created = postAs("/sales-orders", order(customer(), line(product("AZU-1", "product", "1"), "1", "20")));
		String note = id(postAs("/sales-orders/" + id(created) + "/delivery-notes",
				delivery(read(created, "$.lines[0].id"), "1")));
		getAsOther("/sales-orders?status=all").andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/sales-orders/" + id(created)).andExpect(status().isNotFound());
		getAsOther("/delivery-notes").andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/delivery-notes/" + note).andExpect(status().isNotFound());
	}

	private static String order(String customer, String lines) {
		return "{\"customerId\": \"%s\", \"orderDate\": \"2026-11-02\", \"lines\": [%s]}".formatted(customer, lines);
	}

	private static String delivery(String line, String quantity) {
		return "{\"deliveredOn\": \"2026-11-03\", \"lines\": [{\"orderLineId\": \"%s\", \"quantity\": \"%s\"}]}"
			.formatted(line, quantity);
	}

}
