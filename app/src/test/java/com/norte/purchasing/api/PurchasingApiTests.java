package com.norte.purchasing.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.norte.support.ApiTest;
import org.junit.jupiter.api.Test;

/** Pedidos de compra, recepciones y facturas de proveedor (pasos 4.1 y 4.2). */
class PurchasingApiTests extends ApiTest {

	@Test
	void anOrderIsSentAndReceivedInParts() throws Exception {
		String clay = product("ARC-1", "product", "3");
		var created = postAs("/purchase-orders", order(supplier(), line(clay, "100", "1.75")));
		created.andExpect(status().isCreated())
			.andExpect(jsonPath("$.number").value("PC2026-00001"))
			.andExpect(jsonPath("$.status").value("draft"))
			.andExpect(jsonPath("$.totals.base.amount").value("175.00"));
		String id = id(created);
		String line = read(created, "$.lines[0].id");

		postAs("/purchase-orders/" + id + "/goods-receipts", receipt(line, "40")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("purchase_order.not_sent"));
		postAs("/purchase-orders/" + id + "/send", "{}").andExpect(status().isOk())
			.andExpect(jsonPath("$.sentTo").value("ventas@arcillas.test"));
		var received = postAs("/purchase-orders/" + id + "/goods-receipts", receipt(line, "40"));
		received.andExpect(status().isCreated())
			.andExpect(jsonPath("$.number").value("RC2026-00001"))
			.andExpect(jsonPath("$.purchaseOrder.number").value("PC2026-00001"));
		getAs("/purchase-orders?status=to_receive").andExpect(jsonPath("$.items[0].receiptStatus").value("partial"));
		postAs("/purchase-orders/" + id + "/goods-receipts", receipt(line, "60.1"))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("order_line.exceeds"));
		postAs("/purchase-orders/" + id + "/goods-receipts", receipt(line, "60")).andExpect(status().isCreated());
		getAs("/purchase-orders/" + id).andExpect(jsonPath("$.status").value("completed"))
			.andExpect(jsonPath("$.goodsReceipts", hasSize(2)));

		postAs("/goods-receipts/" + id(received) + "/void", "").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("voided"));
		getAs("/purchase-orders/" + id).andExpect(jsonPath("$.status").value("sent"))
			.andExpect(jsonPath("$.lines[0].receivedQuantity").value("60"));
		actAs("/purchase-orders/" + id + "/cancel", 4).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("purchase_order.in_progress"));
		getAs("/search?q=PC2026").andExpect(jsonPath("$.documents[0].kind").value("purchase_order"));
	}

	@Test
	void aSupplierInvoiceIsRegisteredAndPaid() throws Exception {
		String supplier = supplier();
		String order = id(postAs("/purchase-orders", order(supplier, line(null, "1", "100"))));
		String body = """
				{"supplierId": "%s", "supplierNumber": "F-881", "issueDate": "2026-11-05", "purchaseOrderId": "%s",
				 "lines": [%s]}""".formatted(supplier, order, line(null, "1", "100"));
		var created = postAs("/supplier-invoices", body);
		created.andExpect(status().isCreated())
			.andExpect(jsonPath("$.number").value("FP2026-00001"))
			.andExpect(jsonPath("$.purchaseOrder.number").value("PC2026-00001"))
			.andExpect(jsonPath("$.totals.outstanding.amount").value("0.00"));
		String id = id(created);
		postAs("/supplier-invoices", body.replace("F-881", "f-881")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("supplier_invoice.number.duplicate"));

		actAs("/supplier-invoices/" + id + "/register", 0).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("registered"))
			.andExpect(jsonPath("$.dues", hasSize(1)))
			.andExpect(jsonPath("$.totals.outstanding.amount").value("121.00"));
		putAs("/supplier-invoices/" + id, body, "\"1\"").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("supplier_invoice.not_draft"));

		postAs("/supplier-invoices/" + id + "/payments", payment("121.01")).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("payment.amount.exceeds"));
		var paid = postAs("/supplier-invoices/" + id + "/payments", payment("121"));
		paid.andExpect(status().isCreated()).andExpect(jsonPath("$.paymentStatus").value("paid"));
		getAs("/supplier-invoices?status=unpaid").andExpect(jsonPath("$.items", hasSize(0)));
		getAs("/supplier-invoices?status=paid&q=f-88").andExpect(jsonPath("$.items", hasSize(1)));
		actAs("/supplier-invoices/" + id + "/void", 2).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("supplier_invoice.paid"));

		String payment = read(paid, "$.payments[0].id");
		mvc.perform(delete(API + "/supplier-invoices/" + id + "/payments/" + payment).with(userOf(TENANT_A)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.paymentStatus").value("unpaid"));
		actAs("/supplier-invoices/" + id + "/void", 3).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("voided"));
		// Anulada, su número vuelve a estar libre.
		postAs("/supplier-invoices", body).andExpect(status().isCreated());
	}

	@Test
	void withholdingReducesWhatIsOwed() throws Exception {
		List<String> withholding = read(getAs("/settings/tax-types"), "$.items[?(@.name == 'IRPF profesionales')].id");
		String id = id(postAs("/supplier-invoices", """
				{"supplierId": "%s", "supplierNumber": "7", "issueDate": "2026-11-05", "withholdingTaxTypeId": "%s",
				 "lines": [%s]}""".formatted(supplier(), withholding.getFirst(), line(null, "1", "100")))
			.andExpect(jsonPath("$.totals.withholding.amount").value("15.00"))
			.andExpect(jsonPath("$.totals.total.amount").value("106.00")));
		actAs("/supplier-invoices/" + id + "/register", 0)
			.andExpect(jsonPath("$.dues[0].amount.amount").value("106.00"));
	}

	@Test
	void onlySuppliersCanSell() throws Exception {
		postAs("/purchase-orders", order(customer(), line(null, "1", "100"))).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].code").value(contains("purchase.supplier.invalid")));
	}

	@Test
	void anotherTenantSeesNothing() throws Exception {
		String order = id(postAs("/purchase-orders", order(supplier(), line(null, "1", "100"))));
		getAsOther("/purchase-orders?status=all").andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/purchase-orders/" + order).andExpect(status().isNotFound());
		getAsOther("/supplier-invoices").andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/goods-receipts").andExpect(jsonPath("$.items", hasSize(0)));
	}

	private static String order(String supplier, String lines) {
		return "{\"supplierId\": \"%s\", \"orderDate\": \"2026-11-02\", \"lines\": [%s]}".formatted(supplier, lines);
	}

	private static String receipt(String line, String quantity) {
		return "{\"receivedOn\": \"2026-11-04\", \"lines\": [{\"orderLineId\": \"%s\", \"quantity\": \"%s\"}]}"
			.formatted(line, quantity);
	}

	private static String payment(String amount) {
		return "{\"paidOn\": \"2026-12-01\", \"amount\": %s}".formatted(money(amount));
	}

}
