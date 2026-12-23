package com.norte.purchasing.domain;

import java.math.BigDecimal;
import java.util.UUID;

import com.norte.shared.domain.pricing.DocumentLine;
import com.norte.shared.domain.pricing.LineData;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Línea de un pedido de compra, con lo que se ha recibido de ella. */
@Entity
@Table(schema = "purchasing", name = "purchase_order_line")
public class PurchaseOrderLine extends DocumentLine {

	@Column(name = "needs_receipt", nullable = false)
	private boolean needsReceipt;

	@Column(name = "received_quantity", nullable = false, precision = 19, scale = 4)
	private BigDecimal received = BigDecimal.ZERO;

	protected PurchaseOrderLine() {
	}

	PurchaseOrderLine(UUID tenantId, int position, LineData data, boolean needsReceipt) {
		super(tenantId, position, data);
		this.needsReceipt = needsReceipt;
	}

	void receive(BigDecimal quantity) {
		BigDecimal value = received.add(quantity);
		if (value.signum() < 0 || value.compareTo(data().quantity()) > 0) {
			throw new IllegalArgumentException("Out of the ordered quantity: " + value);
		}
		this.received = value;
	}

	public boolean needsReceipt() {
		return needsReceipt;
	}

	public BigDecimal received() {
		return received;
	}

	public BigDecimal pending() {
		return needsReceipt ? data().quantity().subtract(received) : BigDecimal.ZERO;
	}

}
