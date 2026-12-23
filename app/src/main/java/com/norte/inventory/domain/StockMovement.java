package com.norte.inventory.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** Entrada o salida de un producto en un almacén (paso 7.1). No se cambia ni se borra. */
@Entity
@Immutable
@Table(schema = "inventory", name = "stock_movement")
public class StockMovement {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false)
	private UUID tenantId;

	@Column(name = "warehouse_id", nullable = false)
	private UUID warehouseId;

	@Column(name = "product_id", nullable = false)
	private UUID productId;

	@Column(name = "issue_date", nullable = false)
	private LocalDate issueDate;

	@Column(nullable = false)
	private String kind;

	@Column(nullable = false, precision = 19, scale = 4)
	private BigDecimal quantity;

	@Column(name = "document_id")
	private UUID documentId;

	@Column(name = "document_number", length = 20)
	private String documentNumber;

	@Column(nullable = false)
	private boolean voided;

	@Column(length = 200)
	private String note;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	protected StockMovement() {
	}

	/** De una recepción o un albarán. {@code quantity} es positiva si entra. */
	public static StockMovement ofDocument(UUID tenantId, UUID warehouseId, UUID productId, LocalDate date, Kind kind,
			BigDecimal quantity, UUID documentId, String documentNumber, Instant now) {
		StockMovement movement = new StockMovement(tenantId, warehouseId, productId, date, kind, quantity, null, now);
		movement.documentId = Objects.requireNonNull(documentId, "documentId");
		movement.documentNumber = documentNumber;
		return movement;
	}

	/** De un recuento o un traspaso. */
	public static StockMovement manual(UUID tenantId, UUID warehouseId, UUID productId, LocalDate date, Kind kind,
			BigDecimal quantity, String note, Instant now) {
		return new StockMovement(tenantId, warehouseId, productId, date, kind, quantity, note, now);
	}

	private StockMovement(UUID tenantId, UUID warehouseId, UUID productId, LocalDate date, Kind kind,
			BigDecimal quantity, String note, Instant now) {
		if (quantity.signum() == 0) {
			throw new IllegalArgumentException("A movement needs a quantity");
		}
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.warehouseId = Objects.requireNonNull(warehouseId, "warehouseId");
		this.productId = Objects.requireNonNull(productId, "productId");
		this.issueDate = Objects.requireNonNull(date, "date");
		this.kind = kind.code();
		this.quantity = quantity;
		this.note = note;
		this.createdAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	/** El que lo deshace al anular su documento. */
	public StockMovement undo(Instant now) {
		StockMovement opposite = ofDocument(tenantId, warehouseId, productId, issueDate, kind(), quantity.negate(),
				documentId, documentNumber, now);
		opposite.voided = true;
		return opposite;
	}

	public UUID id() {
		return id;
	}

	public UUID warehouseId() {
		return warehouseId;
	}

	public UUID productId() {
		return productId;
	}

	public LocalDate date() {
		return issueDate;
	}

	public Kind kind() {
		return Kind.valueOf(kind.toUpperCase(Locale.ROOT));
	}

	public BigDecimal quantity() {
		return quantity;
	}

	public Optional<UUID> documentId() {
		return Optional.ofNullable(documentId);
	}

	public String documentNumber() {
		return documentNumber;
	}

	/** Si deshace el de un documento anulado. */
	public boolean isVoided() {
		return voided;
	}

	public Optional<String> note() {
		return Optional.ofNullable(note);
	}

	public Instant createdAt() {
		return createdAt;
	}

	public enum Kind {

		RECEIPT, DELIVERY, ADJUSTMENT, TRANSFER;

		public String code() {
			return name().toLowerCase(Locale.ROOT);
		}

		public static Optional<Kind> fromCode(String code) {
			return Stream.of(values()).filter(kind -> kind.code().equals(code)).findFirst();
		}

	}

}
