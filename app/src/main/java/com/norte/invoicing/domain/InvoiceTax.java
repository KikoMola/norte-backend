package com.norte.invoicing.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

import com.norte.shared.domain.pricing.DocumentCalculator.TaxLine;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Fila del desglose de una factura emitida (IVA, recargo o retención), guardada como dato: no se recalcula. */
@Entity
@Table(schema = "invoicing", name = "invoice_tax")
public class InvoiceTax {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, updatable = false)
	private String kind;

	@Column(nullable = false, updatable = false, precision = 7, scale = 4)
	private BigDecimal rate;

	@Column(nullable = false, updatable = false, precision = 19, scale = 2)
	private BigDecimal base;

	@Column(nullable = false, updatable = false, precision = 19, scale = 2)
	private BigDecimal amount;

	protected InvoiceTax() {
	}

	InvoiceTax(UUID tenantId, TaxLine line) {
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.kind = line.kind().code();
		this.rate = line.rate().value();
		this.base = line.base().amount();
		this.amount = line.amount().amount();
	}

	public TaxLine toTaxLine() {
		return new TaxLine(TaxLine.Kind.fromCode(kind), new Percentage(rate), Money.of(base, Money.EUR),
				Money.of(amount, Money.EUR));
	}

}
