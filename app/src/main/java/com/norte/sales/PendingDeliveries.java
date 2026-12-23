package com.norte.sales;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/** API pública de {@code sales} para el inventario (paso 5.4): lo que hay comprometido con clientes. */
public interface PendingDeliveries {

	/** Cantidad por entregar de cada producto en los pedidos sin cancelar; los que no tienen nada no aparecen. */
	Map<UUID, BigDecimal> byProduct();

}
