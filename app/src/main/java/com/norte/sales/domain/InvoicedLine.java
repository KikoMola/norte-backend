package com.norte.sales.domain;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Lo que una factura se ha llevado de una línea de pedido (paso 3.6). */
@Entity
@Table(schema = "sales", name = "invoiced_line")
public class InvoicedLine {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "order_id", nullable = false, updatable = false)
	private UUID orderId;

	@Column(name = "order_line_id", nullable = false, updatable = false)
	private UUID orderLineId;

	@Column(name = "invoice_id", nullable = false, updatable = false)
	private UUID invoiceId;

	@Column(nullable = false, updatable = false, precision = 19, scale = 4)
	private BigDecimal quantity;

	protected InvoicedLine() {
	}

	public InvoicedLine(UUID tenantId, UUID orderId, UUID orderLineId, UUID invoiceId, BigDecimal quantity) {
		this.id = UUID.randomUUID();
		this.tenantId = tenantId;
		this.orderId = orderId;
		this.orderLineId = orderLineId;
		this.invoiceId = invoiceId;
		this.quantity = quantity;
	}

	public UUID orderId() {
		return orderId;
	}

	public UUID orderLineId() {
		return orderLineId;
	}

	public UUID invoiceId() {
		return invoiceId;
	}

	public BigDecimal quantity() {
		return quantity;
	}

}
