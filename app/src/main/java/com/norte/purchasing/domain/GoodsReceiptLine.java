package com.norte.purchasing.domain;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Línea de una recepción. */
@Entity
@Table(schema = "purchasing", name = "goods_receipt_line")
public class GoodsReceiptLine {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false)
	private short position;

	@Column(name = "order_line_id", nullable = false)
	private UUID orderLineId;

	@Column(name = "product_id")
	private UUID productId;

	@Column(nullable = false, length = 1000)
	private String description;

	@Column(nullable = false)
	private String unit;

	@Column(nullable = false, precision = 19, scale = 4)
	private BigDecimal quantity;

	protected GoodsReceiptLine() {
	}

	GoodsReceiptLine(UUID tenantId, int position, PurchaseOrderLine line, BigDecimal quantity) {
		this.id = UUID.randomUUID();
		this.tenantId = tenantId;
		this.position = (short) position;
		this.orderLineId = line.id();
		this.productId = line.data().productId();
		this.description = line.data().description();
		this.unit = line.data().unit();
		this.quantity = quantity;
	}

	int position() {
		return position;
	}

	public UUID orderLineId() {
		return orderLineId;
	}

	public Optional<UUID> productId() {
		return Optional.ofNullable(productId);
	}

	public String description() {
		return description;
	}

	public String unit() {
		return unit;
	}

	public BigDecimal quantity() {
		return quantity;
	}

}
