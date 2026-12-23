package com.norte.shared.domain.pricing;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;

/**
 * Datos de una línea con sus porcentajes y su base ya calculada.
 * @param unitPrice sin impuestos
 * @param base {@code cantidad × precio × (1 − descuento)} en céntimos
 */
public record LineData(UUID productId, String description, BigDecimal quantity, String unit, Money unitPrice,
		Percentage discount, UUID taxTypeId, Percentage vatRate, Percentage surchargeRate, Money base) {

	public LineData {
		Objects.requireNonNull(description, "description");
		Objects.requireNonNull(quantity, "quantity");
		Objects.requireNonNull(unit, "unit");
		Objects.requireNonNull(unitPrice, "unitPrice");
		Objects.requireNonNull(discount, "discount");
		Objects.requireNonNull(taxTypeId, "taxTypeId");
		Objects.requireNonNull(vatRate, "vatRate");
		Objects.requireNonNull(surchargeRate, "surchargeRate");
		Objects.requireNonNull(base, "base");
	}

}
