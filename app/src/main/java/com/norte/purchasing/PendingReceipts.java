package com.norte.purchasing;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/** API pública de {@code purchasing} para el inventario (paso 7.3): lo que está por llegar. */
public interface PendingReceipts {

	/** Cantidad por recibir de cada producto en los pedidos enviados; los que no tienen nada no aparecen. */
	Map<UUID, BigDecimal> byProduct();

}
