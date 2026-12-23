package com.norte.treasury.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.norte.shared.domain.Money;
import com.norte.treasury.domain.DirectDebitBatch.Charge;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Recibo de una remesa. */
@Entity
@Table(schema = "treasury", name = "direct_debit_batch_item")
public class DirectDebitBatchItem {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false)
	private short position;

	@Column(name = "due_item_id", nullable = false, updatable = false)
	private UUID dueItemId;

	@Column(name = "mandate_id", nullable = false, updatable = false)
	private UUID mandateId;

	@Column(nullable = false, updatable = false, precision = 19, scale = 2)
	private BigDecimal amount;

	@Column(name = "settlement_id")
	private UUID settlementId;

	@Column(nullable = false)
	private boolean returned;

	protected DirectDebitBatchItem() {
	}

	DirectDebitBatchItem(UUID tenantId, int position, Charge charge) {
		this.id = UUID.randomUUID();
		this.tenantId = tenantId;
		this.position = (short) position;
		this.dueItemId = charge.dueItemId();
		this.mandateId = charge.mandateId();
		this.amount = charge.amount().amount();
	}

	void settle(UUID settlementId) {
		this.settlementId = Objects.requireNonNull(settlementId, "settlementId");
	}

	void unsettle() {
		this.settlementId = null;
	}

	/** El banco lo ha devuelto. Devuelve el cobro que hay que quitar. */
	public UUID giveBack() {
		if (settlementId == null || returned) {
			throw new IllegalStateException("Only a collected item can be returned");
		}
		this.returned = true;
		UUID settlement = settlementId;
		this.settlementId = null;
		return settlement;
	}

	int position() {
		return position;
	}

	public UUID dueItemId() {
		return dueItemId;
	}

	public UUID mandateId() {
		return mandateId;
	}

	public Money amount() {
		return Money.of(amount, Money.EUR);
	}

	public Optional<UUID> settlementId() {
		return Optional.ofNullable(settlementId);
	}

	public boolean isReturned() {
		return returned;
	}

}
