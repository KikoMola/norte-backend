package com.norte.inventory.infrastructure;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.norte.inventory.application.StockBalances;
import com.norte.shared.application.TenantContext;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class JdbcStockBalances implements StockBalances {

	private static final String ADD = """
			insert into inventory.stock_balance (tenant_id, warehouse_id, product_id, quantity)
			values (:tenant, :warehouse, :product, :quantity)
			on conflict (tenant_id, product_id, warehouse_id)
			do update set quantity = inventory.stock_balance.quantity + excluded.quantity
			returning quantity""";

	private final JdbcClient jdbc;

	JdbcStockBalances(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void add(UUID warehouseId, UUID productId, BigDecimal quantity) {
		upsert(warehouseId, productId, quantity);
	}

	/** Sumar cero también bloquea la fila, y sirve aunque aún no exista. */
	@Override
	public BigDecimal lock(UUID warehouseId, UUID productId) {
		return upsert(warehouseId, productId, BigDecimal.ZERO);
	}

	private BigDecimal upsert(UUID warehouseId, UUID productId, BigDecimal quantity) {
		return jdbc.sql(ADD)
			.param("tenant", TenantContext.requireTenantId())
			.param("warehouse", warehouseId)
			.param("product", productId)
			.param("quantity", quantity)
			.query(BigDecimal.class)
			.single();
	}

	@Override
	public Map<UUID, BigDecimal> byProduct() {
		return read("select product_id as id, sum(quantity) as quantity from inventory.stock_balance group by product_id",
				Map.of());
	}

	@Override
	public Map<UUID, BigDecimal> byWarehouse(UUID productId) {
		return read("select warehouse_id as id, quantity from inventory.stock_balance where product_id = :product",
				Map.of("product", productId));
	}

	@Override
	public boolean hasStock(UUID warehouseId) {
		return jdbc
			.sql("select exists (select 1 from inventory.stock_balance where warehouse_id = :warehouse and quantity <> 0)")
			.param("warehouse", warehouseId)
			.query(Boolean.class)
			.single();
	}

	private Map<UUID, BigDecimal> read(String sql, Map<String, ?> params) {
		var result = new HashMap<UUID, BigDecimal>();
		jdbc.sql(sql)
			.params(params)
			.query((row, index) -> result.put(row.getObject("id", UUID.class), row.getBigDecimal("quantity")))
			.list();
		return result;
	}

}
