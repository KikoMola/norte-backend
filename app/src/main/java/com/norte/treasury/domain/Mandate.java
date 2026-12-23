package com.norte.treasury.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import com.norte.shared.domain.Iban;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Mandato SEPA (paso 4.4): un cliente autoriza a cobrarle por recibo en su cuenta. */
@Entity
@Table(schema = "treasury", name = "direct_debit_mandate")
public class Mandate {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "company_id", nullable = false, updatable = false)
	private UUID companyId;

	@Column(nullable = false, updatable = false, length = 35)
	private String reference;

	@Column(nullable = false, updatable = false, length = 34)
	private String iban;

	@Column(name = "signed_on", nullable = false, updatable = false)
	private LocalDate signedOn;

	@Column(nullable = false)
	private boolean active;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected Mandate() {
	}

	public Mandate(UUID tenantId, UUID companyId, String reference, Iban iban, LocalDate signedOn, Instant now) {
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.companyId = Objects.requireNonNull(companyId, "companyId");
		this.reference = Objects.requireNonNull(reference, "reference");
		this.iban = iban.value();
		this.signedOn = Objects.requireNonNull(signedOn, "signedOn");
		this.active = true;
		this.createdAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	/** Deja de valer; las remesas ya hechas con él se conservan. */
	public void revoke() {
		this.active = false;
	}

	public UUID id() {
		return id;
	}

	public UUID companyId() {
		return companyId;
	}

	public String reference() {
		return reference;
	}

	public Iban iban() {
		return new Iban(iban);
	}

	public LocalDate signedOn() {
		return signedOn;
	}

	public boolean isActive() {
		return active;
	}

	public Instant createdAt() {
		return createdAt;
	}

}
