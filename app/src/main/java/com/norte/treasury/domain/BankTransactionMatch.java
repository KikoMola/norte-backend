package com.norte.treasury.domain;

import java.math.BigDecimal;
import java.util.UUID;

import com.norte.shared.domain.Money;
import com.norte.treasury.domain.BankTransaction.Match;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Fila de {@link BankTransaction.Match}. */
@Entity
@Table(schema = "treasury", name = "bank_transaction_match")
public class BankTransactionMatch {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false)
	private short position;

	@Column(nullable = false)
	private String direction;

	@Column(nullable = false, precision = 19, scale = 2)
	private BigDecimal amount;

	@Column(name = "source_id")
	private UUID sourceId;

	@Column(name = "document_number", nullable = false, length = 60)
	private String documentNumber;

	@Column(name = "settlement_id")
	private UUID settlementId;

	@Column(name = "batch_id")
	private UUID batchId;

	@Column(name = "settled_batch", nullable = false)
	private boolean settledBatch;

	protected BankTransactionMatch() {
	}

	BankTransactionMatch(UUID tenantId, int position, Match match) {
		this.id = UUID.randomUUID();
		this.tenantId = tenantId;
		this.position = (short) position;
		this.direction = match.direction().code();
		this.amount = match.amount().amount();
		this.sourceId = match.sourceId();
		this.documentNumber = match.number();
		this.settlementId = match.settlementId();
		this.batchId = match.batchId();
		this.settledBatch = match.settledBatch();
	}

	int position() {
		return position;
	}

	Match toMatch() {
		return new Match(Direction.fromCode(direction), Money.of(amount, Money.EUR), sourceId, documentNumber,
				settlementId, batchId, settledBatch);
	}

}
