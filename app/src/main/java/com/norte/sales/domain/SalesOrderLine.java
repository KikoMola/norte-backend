package com.norte.sales.domain;

import java.math.BigDecimal;
import java.util.UUID;

import com.norte.shared.domain.pricing.DocumentLine;
import com.norte.shared.domain.pricing.LineData;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Línea de un pedido, con lo que se ha entregado y facturado de ella. */
@Entity
@Table(schema = "sales", name = "sales_order_line")
public class SalesOrderLine extends DocumentLine {

	@Column(name = "needs_delivery", nullable = false)
	private boolean needsDelivery;

	@Column(name = "delivered_quantity", nullable = false, precision = 19, scale = 4)
	private BigDecimal delivered = BigDecimal.ZERO;

	@Column(name = "invoiced_quantity", nullable = false, precision = 19, scale = 4)
	private BigDecimal invoiced = BigDecimal.ZERO;

	protected SalesOrderLine() {
	}

	SalesOrderLine(UUID tenantId, int position, LineData data, boolean needsDelivery) {
		super(tenantId, position, data);
		this.needsDelivery = needsDelivery;
	}

	void deliver(BigDecimal quantity) {
		this.delivered = within(delivered.add(quantity));
	}

	void invoice(BigDecimal quantity) {
		this.invoiced = within(invoiced.add(quantity));
	}

	private BigDecimal within(BigDecimal value) {
		if (value.signum() < 0 || value.compareTo(data().quantity()) > 0) {
			throw new IllegalArgumentException("Out of the ordered quantity: " + value);
		}
		return value;
	}

	public boolean needsDelivery() {
		return needsDelivery;
	}

	public BigDecimal delivered() {
		return delivered;
	}

	public BigDecimal invoiced() {
		return invoiced;
	}

	public BigDecimal pendingDelivery() {
		return needsDelivery ? data().quantity().subtract(delivered) : BigDecimal.ZERO;
	}

	BigDecimal invoiceable() {
		return (needsDelivery ? delivered : data().quantity()).subtract(invoiced);
	}

}
