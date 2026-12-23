package com.norte.treasury.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.norte.shared.domain.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/**
 * Vencimiento de una factura emitida o de proveedor (paso 4.3). Es una copia de solo lectura para listarlos juntos: se
 * rehace a partir de la factura ({@code DueItemSync}).
 */
@Entity
@Immutable
@Table(schema = "treasury", name = "due_item")
public class DueItem {

	@Id
	private UUID id;

	@Column(nullable = false)
	private String direction;

	@Column(name = "source_id", nullable = false)
	private UUID sourceId;

	@Column(name = "document_number", nullable = false)
	private String documentNumber;

	@Column(name = "party_id", nullable = false)
	private UUID partyId;

	@Column(name = "party_name", nullable = false)
	private String partyName;

	@Column(name = "due_date", nullable = false)
	private LocalDate dueDate;

	@Column(nullable = false, precision = 19, scale = 2)
	private BigDecimal amount;

	@Column(nullable = false, precision = 19, scale = 2)
	private BigDecimal settled;

	@Column(nullable = false)
	private String means;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	protected DueItem() {
	}

	public UUID id() {
		return id;
	}

	public Direction direction() {
		return Direction.fromCode(direction);
	}

	/** La factura. */
	public UUID sourceId() {
		return sourceId;
	}

	public String documentNumber() {
		return documentNumber;
	}

	public UUID partyId() {
		return partyId;
	}

	public String partyName() {
		return partyName;
	}

	public LocalDate dueDate() {
		return dueDate;
	}

	public Money amount() {
		return Money.of(amount, Money.EUR);
	}

	public Money outstanding() {
		return Money.of(amount.subtract(settled), Money.EUR);
	}

	public String means() {
		return means;
	}

	public boolean isOverdue(LocalDate today) {
		return outstanding().isPositive() && dueDate.isBefore(today);
	}

}
