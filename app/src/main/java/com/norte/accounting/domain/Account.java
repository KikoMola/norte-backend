package com.norte.accounting.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** Cuenta contable (paso 5.1). Su primera cifra es el grupo del PGC. */
@Entity
@Table(schema = "accounting", name = "account")
public class Account {

	private static final Pattern CODE = Pattern.compile("^[1-7][0-9]{2,9}$");

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, updatable = false, length = 10)
	private String code;

	@Column(nullable = false, length = 150)
	private String name;

	@Column(nullable = false)
	private boolean archived;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected Account() {
	}

	public Account(UUID tenantId, String code, String name, Instant now) {
		if (!isCode(code)) {
			throw new IllegalArgumentException("Invalid account code: " + code);
		}
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.code = code;
		this.name = Objects.requireNonNull(name, "name");
		this.createdAt = now.truncatedTo(ChronoUnit.MICROS);
		this.updatedAt = this.createdAt;
	}

	/** De tres a diez cifras, de los grupos 1 a 7. */
	public static boolean isCode(String code) {
		return code != null && CODE.matcher(code).matches();
	}

	public void update(String name, boolean archived, Instant now) {
		this.name = Objects.requireNonNull(name, "name");
		this.archived = archived;
		this.updatedAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	public UUID id() {
		return id;
	}

	public String code() {
		return code;
	}

	public String name() {
		return name;
	}

	public Nature nature() {
		return Nature.of(code);
	}

	/** Si la usan los asientos automáticos. */
	public boolean isAutomatic() {
		return ChartOfAccounts.AUTOMATIC.contains(code);
	}

	public boolean isArchived() {
		return archived;
	}

	public long version() {
		return version == null ? 0 : version;
	}

	/** De balance (grupos 1 a 5), gasto (6) o ingreso (7). */
	public enum Nature {

		BALANCE, EXPENSE, INCOME;

		public static Nature of(String code) {
			return switch (code.charAt(0)) {
				case '6' -> EXPENSE;
				case '7' -> INCOME;
				default -> BALANCE;
			};
		}

		public String code() {
			return name().toLowerCase(Locale.ROOT);
		}

	}

}
