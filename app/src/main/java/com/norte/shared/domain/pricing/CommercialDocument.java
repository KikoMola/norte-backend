package com.norte.shared.domain.pricing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;

/**
 * Lo común a presupuestos y pedidos (paso 3.3, ADR 0011): número, a quién va, fecha, notas y totales. No llevan
 * retención: eso es de la factura.
 */
@MappedSuperclass
public abstract class CommercialDocument {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, updatable = false, length = 20)
	private String number;

	@Column(name = "party_id", nullable = false)
	private UUID partyId;

	@Column(name = "party_name", nullable = false, length = 200)
	private String partyName;

	@Column(name = "issue_date", nullable = false)
	private LocalDate issueDate;

	@Column(name = "equivalence_surcharge", nullable = false)
	private boolean equivalenceSurcharge;

	@Column(length = 1000)
	private String notes;

	@Column(name = "total_base", nullable = false, precision = 19, scale = 2)
	private BigDecimal totalBase;

	@Column(name = "total_vat", nullable = false, precision = 19, scale = 2)
	private BigDecimal totalVat;

	@Column(name = "total_surcharge", nullable = false, precision = 19, scale = 2)
	private BigDecimal totalSurcharge;

	@Column(nullable = false, precision = 19, scale = 2)
	private BigDecimal total;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected CommercialDocument() {
	}

	protected CommercialDocument(UUID tenantId, String number, Header header, Totals totals, Instant now) {
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.number = Objects.requireNonNull(number, "number");
		this.createdAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
		revise(header, totals, now);
	}

	protected final void revise(Header header, Totals totals, Instant now) {
		this.partyId = header.partyId();
		this.partyName = header.partyName();
		this.issueDate = header.issueDate();
		this.equivalenceSurcharge = header.equivalenceSurcharge();
		this.notes = header.notes();
		this.totalBase = totals.base().rounded().amount();
		this.totalVat = totals.vat().rounded().amount();
		this.totalSurcharge = totals.surcharge().rounded().amount();
		this.total = totals.total().rounded().amount();
		touch(now);
	}

	protected final void touch(Instant now) {
		this.updatedAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
	}

	public UUID id() {
		return id;
	}

	public UUID tenantId() {
		return tenantId;
	}

	public String number() {
		return number;
	}

	public UUID partyId() {
		return partyId;
	}

	public String partyName() {
		return partyName;
	}

	public LocalDate issueDate() {
		return issueDate;
	}

	public boolean equivalenceSurcharge() {
		return equivalenceSurcharge;
	}

	public Optional<String> notes() {
		return Optional.ofNullable(notes);
	}

	public Money total() {
		return Money.of(total, Money.EUR);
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

	/** Cabecera ya validada. */
	public record Header(UUID partyId, String partyName, LocalDate issueDate, boolean equivalenceSurcharge,
			String notes) {

		public Header {
			Objects.requireNonNull(partyId, "partyId");
			Objects.requireNonNull(partyName, "partyName");
			Objects.requireNonNull(issueDate, "issueDate");
		}

	}

}
