package com.norte.inventory.application;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/** Saldos por almacén y producto (paso 7.1). Lo implementa la infraestructura con SQL. */
public interface StockBalances {

	/** Suma esa cantidad al saldo; crea la fila si no existe. */
	void add(UUID warehouseId, UUID productId, BigDecimal quantity);

	/** El saldo, bloqueado hasta el final de la transacción: nadie lo mueve mientras se decide. */
	BigDecimal lock(UUID warehouseId, UUID productId);

	/** Lo que hay de cada producto entre todos los almacenes; los que nunca se han movido no aparecen. */
	Map<UUID, BigDecimal> byProduct();

	Map<UUID, BigDecimal> byWarehouse(UUID productId);

	/** Si queda algo, a favor o en contra, en ese almacén. */
	boolean hasStock(UUID warehouseId);

}
