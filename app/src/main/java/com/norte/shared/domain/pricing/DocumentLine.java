package com.norte.shared.domain.pricing;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

/**
 * Columnas comunes de la línea de cualquier documento (paso 3.1, ADR 0011). Cada documento tiene su propia tabla de
 * líneas, que las repite y añade las suyas. Lleva los porcentajes que se le aplican, vigentes en la fecha del documento.
 */
@MappedSuperclass
public abstract class DocumentLine {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false)
	private short position;

	@Column(name = "product_id")
	private UUID productId;

	@Column(nullable = false, length = 1000)
	private String description;

	@Column(nullable = false, precision = 19, scale = 4)
	private BigDecimal quantity;

	@Column(nullable = false)
	private String unit;

	@Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
	private BigDecimal unitPrice;

	@Column(nullable = false, precision = 7, scale = 4)
	private BigDecimal discount;

	@Column(name = "tax_type_id", nullable = false)
	private UUID taxTypeId;

	@Column(name = "vat_rate", nullable = false, precision = 7, scale = 4)
	private BigDecimal vatRate;

	@Column(name = "surcharge_rate", nullable = false, precision = 7, scale = 4)
	private BigDecimal surchargeRate;

	@Column(nullable = false, precision = 19, scale = 2)
	private BigDecimal base;

	protected DocumentLine() {
	}

	protected DocumentLine(UUID tenantId, int position, LineData data) {
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.position = (short) position;
		this.productId = data.productId();
		this.description = data.description();
		this.quantity = data.quantity();
		this.unit = data.unit();
		this.unitPrice = data.unitPrice().amount();
		this.discount = data.discount().value();
		this.taxTypeId = data.taxTypeId();
		this.vatRate = data.vatRate().value();
		this.surchargeRate = data.surchargeRate().value();
		this.base = data.base().amount();
	}

	public UUID id() {
		return id;
	}

	public LineData data() {
		return new LineData(productId, description, quantity, unit, Money.of(unitPrice, Money.EUR),
				new Percentage(discount), taxTypeId, new Percentage(vatRate), new Percentage(surchargeRate),
				Money.of(base, Money.EUR));
	}

	public int position() {
		return position;
	}

}
