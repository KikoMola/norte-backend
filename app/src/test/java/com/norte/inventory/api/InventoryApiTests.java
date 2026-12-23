package com.norte.inventory.api;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;

import com.norte.support.ApiTest;
import org.junit.jupiter.api.Test;

import org.springframework.test.web.servlet.ResultActions;

/** Almacenes, movimientos automáticos, recuentos y traspasos de punta a punta (hito 7). */
class InventoryApiTests extends ApiTest {

	@Test
	void receiptsAndDeliveriesMoveTheDefaultWarehouse() throws Exception {
		String tile = product("AZU-1", "product", "20");
		String purchase = id(postAs("/purchase-orders", """
				{"supplierId": "%s", "orderDate": "2026-11-02", "lines": [%s]}""".formatted(supplier(),
				line(tile, "100", "5"))));
		stock(tile, "0", "0", "0");
		postAs("/purchase-orders/" + purchase + "/send", "{}").andExpect(status().isOk());
		stock(tile, "0", "0", "100");
		var receipt = postAs("/purchase-orders/" + purchase + "/goods-receipts",
				quantity("receivedOn", purchaseLine("/purchase-orders/" + purchase), "40"));
		receipt.andExpect(status().isCreated());
		waitForMovements(1);
		stock(tile, "40", "0", "60");

		String sale = id(postAs("/sales-orders", """
				{"customerId": "%s", "orderDate": "2026-11-02", "lines": [%s]}""".formatted(customer(),
				line(tile, "50", "20"))));
		stock(tile, "40", "50", "60");
		getAs("/stock?status=short").andExpect(jsonPath("$.items", hasSize(1)))
			.andExpect(jsonPath("$.items[0].available").value("-10"));
		var note = postAs("/sales-orders/" + sale + "/delivery-notes",
				quantity("deliveredOn", purchaseLine("/sales-orders/" + sale), "10"));
		waitForMovements(2);
		stock(tile, "30", "40", "60");

		postAs("/delivery-notes/" + id(note) + "/void", "").andExpect(status().isOk());
		waitForMovements(3);
		stock(tile, "40", "50", "60");
		getAs("/stock-movements?kind=delivery").andExpect(jsonPath("$.items[*].quantity").value(contains("10", "-10")))
			.andExpect(jsonPath("$.items[0].voided").value(true))
			.andExpect(jsonPath("$.items[0].document.number").value("A2026-00001"));
	}

	@Test
	void aCountLeavesTheStockAtWhatWasCounted() throws Exception {
		String tile = product("AZU-1", "product", "20");
		String main = main();
		adjust(main, tile, "12.5").andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value("12.5"));
		adjust(main, tile, "10").andExpect(jsonPath("$.items[0].quantity").value("-2.5"));
		adjust(main, tile, "10").andExpect(jsonPath("$.items", hasSize(0)));
		stock(tile, "10", "0", "0");
		adjust(main, product("SRV-1", "service", "20"), "1").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("stock.product.invalid"));
	}

	@Test
	void aTransferNeedsEnoughStock() throws Exception {
		String tile = product("AZU-1", "product", "20");
		String main = main();
		var shop = postAs("/warehouses", "{\"name\": \"Tienda\"}");
		shop.andExpect(status().isCreated());
		adjust(main, tile, "10").andExpect(status().isOk());

		transfer(main, id(shop), tile, "11").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("stock.insufficient"));
		transfer(main, main, tile, "1").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("stock_transfer.same_warehouse"));
		transfer(main, id(shop), tile, "4").andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(2)));
		getAs("/products/" + tile + "/stock").andExpect(jsonPath("$.stock.onHand").value("10"))
			.andExpect(jsonPath("$.warehouses[*].onHand").value(contains("6", "4")));

		putAs("/warehouses/" + id(shop), "{\"name\": \"Tienda\", \"archived\": true}", etag(shop))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("warehouse.not_empty"));
	}

	@Test
	void thereIsAlwaysOneDefaultWarehouse() throws Exception {
		String main = main();
		putAs("/warehouses/" + main, "{\"name\": \"Nave\", \"isDefault\": false}", etag(getAs("/warehouses/" + main)))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("warehouse.default"));
		postAs("/warehouses", "{\"name\": \"Nave 2\", \"isDefault\": true}").andExpect(status().isCreated());
		getAs("/warehouses").andExpect(jsonPath("$.items[*].isDefault").value(contains(true, false)))
			.andExpect(jsonPath("$.items[0].name").value("Nave 2"));
	}

	@Test
	void anotherTenantSeesNothing() throws Exception {
		String tile = product("AZU-1", "product", "20");
		adjust(main(), tile, "10").andExpect(status().isOk());
		getAsOther("/stock-movements").andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/stock").andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/products/" + tile + "/stock").andExpect(status().isNotFound());
		getAsOther("/warehouses/" + main()).andExpect(status().isNotFound());
	}

	private String main() throws Exception {
		return read(getAs("/warehouses"), "$.items[0].id");
	}

	private String purchaseLine(String order) throws Exception {
		return read(getAs(order), "$.lines[0].id");
	}

	private static String quantity(String dateField, String line, String quantity) {
		return "{\"%s\": \"2026-11-04\", \"lines\": [{\"orderLineId\": \"%s\", \"quantity\": \"%s\"}]}"
			.formatted(dateField, line, quantity);
	}

	private void stock(String product, String onHand, String reserved, String incoming) throws Exception {
		getAs("/products/" + product + "/stock").andExpect(status().isOk())
			.andExpect(jsonPath("$.stock.onHand").value(onHand))
			.andExpect(jsonPath("$.stock.reserved").value(reserved))
			.andExpect(jsonPath("$.stock.incoming").value(incoming));
	}

	private ResultActions adjust(String warehouse, String product, String quantity) throws Exception {
		return postAs("/stock-adjustments", """
				{"warehouseId": "%s", "date": "2026-11-30", "lines": [{"productId": "%s", "quantity": "%s"}]}"""
			.formatted(warehouse, product, quantity));
	}

	private ResultActions transfer(String from, String to, String product, String quantity) throws Exception {
		return postAs("/stock-transfers", """
				{"fromWarehouseId": "%s", "toWarehouseId": "%s", "date": "2026-11-30",
				 "lines": [{"productId": "%s", "quantity": "%s"}]}""".formatted(from, to, product, quantity));
	}

	private void waitForMovements(int total) {
		await().atMost(Duration.ofSeconds(10))
			.untilAsserted(() -> getAs("/stock-movements").andExpect(jsonPath("$.items", hasSize(total))));
	}

}
