package com.norte.treasury.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import com.norte.shared.domain.Iban;
import com.norte.shared.domain.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** Cuenta bancaria del tenant (paso 4.4). Su saldo es el inicial más los movimientos importados desde entonces. */
@Entity
@Table(schema = "treasury", name = "bank_account")
public class BankAccount {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, length = 100)
	private String name;

	@Column(nullable = false, length = 34)
	private String iban;

	@Column(length = 11)
	private String bic;

	@Column(name = "creditor_id", length = 35)
	private String creditorId;

	@Column(name = "opening_balance", nullable = false, precision = 19, scale = 2)
	private BigDecimal openingBalance;

	@Column(name = "opening_date", nullable = false)
	private LocalDate openingDate;

	@Column(nullable = false)
	private boolean archived;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected BankAccount() {
	}

	public static BankAccount create(UUID tenantId, Details details, Instant now) {
		var account = new BankAccount();
		account.id = UUID.randomUUID();
		account.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		account.createdAt = now.truncatedTo(ChronoUnit.MICROS);
		account.update(details, now);
		return account;
	}

	public void update(Details details, Instant now) {
		this.name = details.name();
		this.iban = details.iban().value();
		this.bic = details.bic();
		this.creditorId = details.creditorId() == null ? null : details.creditorId().value();
		this.openingBalance = details.openingBalance().amount();
		this.openingDate = details.openingDate();
		this.archived = details.archived();
		this.updatedAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	public UUID id() {
		return id;
	}

	public Details details() {
		return new Details(name, new Iban(iban), bic, creditorId == null ? null : new CreditorId(creditorId),
				Money.of(openingBalance, Money.EUR), openingDate, archived);
	}

	public long version() {
		return version == null ? 0 : version;
	}

	public Instant createdAt() {
		return createdAt;
	}

	public Instant updatedAt() {
		return updatedAt;
	}

	/** @param creditorId hace falta para remesar; {@code null} si no se usa para eso */
	public record Details(String name, Iban iban, String bic, CreditorId creditorId, Money openingBalance,
			LocalDate openingDate, boolean archived) {
	}

}
