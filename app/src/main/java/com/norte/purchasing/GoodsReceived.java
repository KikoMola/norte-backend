package com.norte.purchasing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/** Ha entrado mercancía de un proveedor (paso 4.1). La escucha el inventario. */
public record GoodsReceived(UUID tenantId, UUID goodsReceiptId, String number, LocalDate date,
		List<Line> lines) implements TenantScoped {

	/** Solo productos del catálogo que se almacenan. */
	public record Line(UUID productId, BigDecimal quantity) {
	}

}
