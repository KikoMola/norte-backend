package com.norte.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/** Ha salido mercancía hacia un cliente (paso 3.5). La escucha el inventario. */
public record DeliveryNoteIssued(UUID tenantId, UUID deliveryNoteId, String number, LocalDate date,
		List<Line> lines) implements TenantScoped {

	/** Solo productos del catálogo que se almacenan. */
	public record Line(UUID productId, BigDecimal quantity) {
	}

}
