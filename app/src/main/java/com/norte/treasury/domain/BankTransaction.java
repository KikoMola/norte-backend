package com.norte.treasury.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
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

/** Movimiento de una cuenta, leído de un extracto (paso 4.5): pendiente, conciliado o apartado. */
@Entity
@Table(schema = "treasury", name = "bank_transaction")
public class BankTransaction {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "bank_account_id", nullable = false, updatable = false)
	private UUID bankAccountId;

	@Column(name = "issue_date", nullable = false, updatable = false)
	private LocalDate issueDate;

	@Column(name = "value_date", nullable = false, updatable = false)
	private LocalDate valueDate;

	@Column(nullable = false, updatable = false, precision = 19, scale = 2)
	private BigDecimal amount;

	@Column(nullable = false, updatable = false, length = 1000)
	private String concept;

	@Column(nullable = false, updatable = false, length = 80)
	private String fingerprint;

	@Column(nullable = false)
	private String status;

	@Column(length = 200)
	private String note;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@JoinColumn(name = "transaction_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<BankTransactionMatch> matches = new ArrayList<>();

	protected BankTransaction() {
	}

	public static BankTransaction imported(UUID tenantId, UUID bankAccountId, Norma43.Movement movement,
			String fingerprint, Instant now) {
		var transaction = new BankTransaction();
		transaction.id = UUID.randomUUID();
		transaction.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		transaction.bankAccountId = bankAccountId;
		transaction.issueDate = movement.operationDate();
		transaction.valueDate = movement.valueDate();
		transaction.amount = movement.amount().amount();
		transaction.concept = movement.concept();
		transaction.fingerprint = fingerprint;
		transaction.status = Status.PENDING.code();
		transaction.createdAt = now.truncatedTo(ChronoUnit.MICROS);
		return transaction;
	}

	public void reconcile(List<Match> with) {
		requirePending();
		for (int i = 0; i < with.size(); i++) {
			matches.add(new BankTransactionMatch(tenantId, i, with.get(i)));
		}
		this.status = Status.RECONCILED.code();
	}

	/** No corresponde a ninguna factura. */
	public void dismiss(String note) {
		requirePending();
		this.status = Status.DISMISSED.code();
		this.note = note;
	}

	/** Vuelve a estar pendiente. Devuelve con qué estaba conciliado, para deshacerlo. */
	public List<Match> undo() {
		if (status() == Status.PENDING) {
			throw new IllegalStateException("The transaction is pending");
		}
		List<Match> undone = matches();
		this.matches.clear();
		this.status = Status.PENDING.code();
		this.note = null;
		return undone;
	}

	private void requirePending() {
		if (status() != Status.PENDING) {
			throw new IllegalStateException("The transaction is already " + status);
		}
	}

	public UUID id() {
		return id;
	}

	public UUID bankAccountId() {
		return bankAccountId;
	}

	public LocalDate operationDate() {
		return issueDate;
	}

	public LocalDate valueDate() {
		return valueDate;
	}

	/** Positivo si entra dinero. */
	public Money amount() {
		return Money.of(amount, Money.EUR);
	}

	public Direction direction() {
		return amount.signum() >= 0 ? Direction.RECEIVABLE : Direction.PAYABLE;
	}

	public String concept() {
		return concept;
	}

	public Status status() {
		return Status.valueOf(status.toUpperCase(Locale.ROOT));
	}

	public Optional<String> note() {
		return Optional.ofNullable(note);
	}

	public List<Match> matches() {
		return matches.stream()
			.sorted(Comparator.comparingInt(BankTransactionMatch::position))
			.map(BankTransactionMatch::toMatch)
			.toList();
	}

	public enum Status {

		PENDING, RECONCILED, DISMISSED;

		public String code() {
			return name().toLowerCase(Locale.ROOT);
		}

	}

	/**
	 * Con qué se ha conciliado: el cobro o pago de una factura, o una remesa.
	 * @param sourceId la factura, o {@code null} si es una remesa
	 * @param number el de la factura o el de la remesa
	 * @param settlementId el cobro o pago que se creó
	 * @param settledBatch si la remesa se dio por cobrada al conciliar
	 */
	public record Match(Direction direction, Money amount, UUID sourceId, String number, UUID settlementId,
			UUID batchId, boolean settledBatch) {
	}

}
