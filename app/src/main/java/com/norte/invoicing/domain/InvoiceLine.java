package com.norte.invoicing.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Línea de una factura (paso 1.13). Lleva los porcentajes que se le aplican: en un borrador, los vigentes en su fecha;
 * al emitir quedan congelados con la factura.
 */
@Entity
@Table(schema = "invoicing", name = "invoice_line")
public class InvoiceLine {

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

	protected InvoiceLine() {
	}

	InvoiceLine(UUID tenantId, int position, LineData data) {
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

	public LineData data() {
		return new LineData(productId, description, quantity, unit, Money.of(unitPrice, Money.EUR),
				new Percentage(discount), taxTypeId, new Percentage(vatRate), new Percentage(surchargeRate),
				Money.of(base, Money.EUR));
	}

	public int position() {
		return position;
	}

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

}
