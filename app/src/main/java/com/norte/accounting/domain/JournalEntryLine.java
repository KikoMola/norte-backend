package com.norte.accounting.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.norte.shared.domain.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Apunte de un asiento: una cuenta al debe o al haber. */
@Entity
@Table(schema = "accounting", name = "journal_entry_line")
public class JournalEntryLine {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, updatable = false)
	private short position;

	@Column(name = "account_id", nullable = false, updatable = false)
	private UUID accountId;

	@Column(nullable = false, updatable = false, precision = 19, scale = 2)
	private BigDecimal debit;

	@Column(nullable = false, updatable = false, precision = 19, scale = 2)
	private BigDecimal credit;

	protected JournalEntryLine() {
	}

	JournalEntryLine(UUID tenantId, int position, Amount amount) {
		this.id = UUID.randomUUID();
		this.tenantId = tenantId;
		this.position = (short) position;
		this.accountId = amount.accountId();
		this.debit = amount.debit().amount();
		this.credit = amount.credit().amount();
	}

	int position() {
		return position;
	}

	Amount amount() {
		return new Amount(accountId, Money.of(debit.subtract(credit), Money.EUR));
	}

	/**
	 * Una cuenta y su importe con signo: positivo, al debe; negativo, al haber. Así una factura rectificativa, que va en
	 * negativo, acaba sola en el otro lado.
	 */
	public record Amount(UUID accountId, Money signed) {

		public Amount {
			Objects.requireNonNull(accountId, "accountId");
			if (signed.isZero()) {
				throw new IllegalArgumentException("A line needs an amount");
			}
		}

		public Money debit() {
			return signed.isPositive() ? signed : Money.zero(Money.EUR);
		}

		public Money credit() {
			return signed.isNegative() ? signed.negate() : Money.zero(Money.EUR);
		}

		Amount opposite() {
			return new Amount(accountId, signed.negate());
		}

	}

	/** Los mismos apuntes con el debe y el haber al revés. */
	public static List<Amount> opposite(List<Amount> amounts) {
		return amounts.stream().map(Amount::opposite).toList();
	}

}
