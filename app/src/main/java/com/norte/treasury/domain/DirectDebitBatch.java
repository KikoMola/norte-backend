package com.norte.treasury.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.norte.shared.domain.Money;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.OptimisticLock;

/** Remesa de recibos (paso 4.4): se crea, se manda al banco y, cuando la abona, se cobra. */
@Entity
@Table(schema = "treasury", name = "direct_debit_batch")
public class DirectDebitBatch {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, updatable = false, length = 20)
	private String number;

	@Column(nullable = false)
	private String status;

	@Column(name = "bank_account_id", nullable = false, updatable = false)
	private UUID bankAccountId;

	@Column(name = "issue_date", nullable = false, updatable = false)
	private LocalDate issueDate;

	@Column(name = "charge_date", nullable = false, updatable = false)
	private LocalDate chargeDate;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@OptimisticLock(excluded = true)
	@JoinColumn(name = "batch_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<DirectDebitBatchItem> items = new ArrayList<>();

	protected DirectDebitBatch() {
	}

	/** @param charges qué vencimiento se cobra y con qué mandato */
	public static DirectDebitBatch create(UUID tenantId, String number, UUID bankAccountId, LocalDate issueDate,
			LocalDate chargeDate, List<Charge> charges, Instant now) {
		if (charges.isEmpty()) {
			throw new IllegalArgumentException("A batch needs at least one item");
		}
		var batch = new DirectDebitBatch();
		batch.id = UUID.randomUUID();
		batch.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		batch.number = number;
		batch.status = Status.OPEN.code();
		batch.bankAccountId = bankAccountId;
		batch.issueDate = issueDate;
		batch.chargeDate = chargeDate;
		batch.createdAt = now.truncatedTo(ChronoUnit.MICROS);
		for (int i = 0; i < charges.size(); i++) {
			batch.items.add(new DirectDebitBatchItem(tenantId, i, charges.get(i)));
		}
		return batch;
	}

	/** Cobrada: cada recibo guarda el cobro que ha creado. */
	public void settle(Map<UUID, UUID> settlements) {
		if (isSettled()) {
			throw new IllegalStateException("The batch is already settled");
		}
		this.status = Status.SETTLED.code();
		items.forEach(item -> item.settle(settlements.get(item.dueItemId())));
	}

	/** Deshace el cobro, al deshacer la conciliación que lo hizo. */
	public void reopen() {
		if (items.stream().anyMatch(DirectDebitBatchItem::isReturned)) {
			throw new IllegalStateException("The batch has returned items");
		}
		this.status = Status.OPEN.code();
		items.forEach(DirectDebitBatchItem::unsettle);
	}

	public UUID id() {
		return id;
	}

	public String number() {
		return number;
	}

	public Status status() {
		return Status.valueOf(status.toUpperCase(Locale.ROOT));
	}

	public boolean isSettled() {
		return status() == Status.SETTLED;
	}

	public UUID bankAccountId() {
		return bankAccountId;
	}

	public LocalDate chargeDate() {
		return chargeDate;
	}

	public Instant createdAt() {
		return createdAt;
	}

	public List<DirectDebitBatchItem> items() {
		return items.stream().sorted(Comparator.comparingInt(DirectDebitBatchItem::position)).toList();
	}

	public Money total() {
		return items.stream().map(DirectDebitBatchItem::amount).reduce(Money.zero(Money.EUR), Money::plus);
	}

	public enum Status {

		OPEN, SETTLED;

		public String code() {
			return name().toLowerCase(Locale.ROOT);
		}

	}

	public record Charge(UUID dueItemId, UUID mandateId, Money amount) {
	}

}
