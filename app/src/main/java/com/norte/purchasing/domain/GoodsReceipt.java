package com.norte.purchasing.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** Recepción (paso 4.1): lo que llega de un pedido de compra. No se cambia: si está mal, se anula y se hace otra. */
@Entity
@Table(schema = "purchasing", name = "goods_receipt")
public class GoodsReceipt {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, updatable = false, length = 20)
	private String number;

	@Column(nullable = false)
	private boolean voided;

	@Column(name = "order_id", nullable = false, updatable = false)
	private UUID orderId;

	@Column(name = "party_id", nullable = false, updatable = false)
	private UUID partyId;

	@Column(name = "party_name", nullable = false, updatable = false, length = 200)
	private String partyName;

	@Column(name = "issue_date", nullable = false, updatable = false)
	private LocalDate issueDate;

	@Column(name = "supplier_reference", updatable = false, length = 60)
	private String supplierReference;

	@Column(updatable = false, length = 1000)
	private String notes;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@JoinColumn(name = "receipt_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<GoodsReceiptLine> lines = new ArrayList<>();

	protected GoodsReceipt() {
	}

	/** @param quantities cantidad que llega de cada línea del pedido */
	public static GoodsReceipt register(PurchaseOrder order, String number, LocalDate date, String supplierReference,
			String notes, Map<UUID, BigDecimal> quantities, Instant now) {
		var receipt = new GoodsReceipt();
		receipt.id = UUID.randomUUID();
		receipt.tenantId = order.tenantId();
		receipt.number = Objects.requireNonNull(number, "number");
		receipt.orderId = order.id();
		receipt.partyId = order.partyId();
		receipt.partyName = order.partyName();
		receipt.issueDate = Objects.requireNonNull(date, "date");
		receipt.supplierReference = supplierReference;
		receipt.notes = notes;
		receipt.createdAt = now.truncatedTo(ChronoUnit.MICROS);
		for (PurchaseOrderLine line : order.lines()) {
			BigDecimal quantity = quantities.get(line.id());
			if (quantity != null) {
				receipt.lines.add(new GoodsReceiptLine(receipt.tenantId, receipt.lines.size(), line, quantity));
			}
		}
		if (receipt.lines.isEmpty()) {
			throw new IllegalArgumentException("A goods receipt needs lines");
		}
		return receipt;
	}

	/** Se anula; no se borra, para que la numeración se entienda. */
	public void voidIt() {
		if (voided) {
			throw new IllegalStateException("The goods receipt is already voided");
		}
		this.voided = true;
	}

	public UUID id() {
		return id;
	}

	public UUID tenantId() {
		return tenantId;
	}

	public String number() {
		return number;
	}

	public boolean isVoided() {
		return voided;
	}

	public UUID orderId() {
		return orderId;
	}

	public UUID partyId() {
		return partyId;
	}

	public String partyName() {
		return partyName;
	}

	public LocalDate issueDate() {
		return issueDate;
	}

	public Optional<String> supplierReference() {
		return Optional.ofNullable(supplierReference);
	}

	public Optional<String> notes() {
		return Optional.ofNullable(notes);
	}

	public Instant createdAt() {
		return createdAt;
	}

	public List<GoodsReceiptLine> lines() {
		return lines.stream().sorted(Comparator.comparingInt(GoodsReceiptLine::position)).toList();
	}

	/** Lo que llegó de cada línea del pedido. */
	public Map<UUID, BigDecimal> quantities() {
		return lines.stream().collect(Collectors.toMap(GoodsReceiptLine::orderLineId, GoodsReceiptLine::quantity));
	}

}
