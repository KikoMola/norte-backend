package com.norte.accounting.domain;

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

import com.norte.accounting.domain.JournalEntryLine.Amount;
import com.norte.shared.domain.Money;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.hibernate.annotations.BatchSize;

/** Asiento (paso 5.2). Cuadra siempre y no se cambia: se anula con otro. */
@Entity
@Table(schema = "accounting", name = "journal_entry")
public class JournalEntry {

	public static final int DESCRIPTION_MAX_LENGTH = 200;

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, updatable = false, length = 20)
	private String number;

	@Column(name = "fiscal_year", nullable = false, updatable = false)
	private int fiscalYear;

	@Column(name = "issue_date", nullable = false, updatable = false)
	private LocalDate issueDate;

	@Column(nullable = false, updatable = false)
	private String kind;

	@Column(nullable = false, updatable = false, length = DESCRIPTION_MAX_LENGTH)
	private String description;

	@Column(name = "source_kind", updatable = false)
	private String sourceKind;

	@Column(name = "source_id", updatable = false)
	private UUID sourceId;

	@Column(name = "settlement_id", updatable = false)
	private UUID settlementId;

	@Column(name = "reverses_id", updatable = false)
	private UUID reversesId;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@OneToMany(cascade = CascadeType.ALL)
	@JoinColumn(name = "entry_id", nullable = false, updatable = false)
	@OrderBy("position")
	@BatchSize(size = 100)
	private List<JournalEntryLine> lines = new ArrayList<>();

	protected JournalEntry() {
	}

	/** @throws IllegalArgumentException si no cuadra o tiene menos de dos líneas */
	public static JournalEntry post(UUID tenantId, String number, int fiscalYear, LocalDate date, Kind kind,
			String description, Origin origin, List<Amount> amounts, Instant now) {
		if (amounts.size() < 2 || !isBalanced(amounts)) {
			throw new IllegalArgumentException("A journal entry needs at least two lines that balance");
		}
		var entry = new JournalEntry();
		entry.id = UUID.randomUUID();
		entry.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		entry.number = Objects.requireNonNull(number, "number");
		entry.fiscalYear = fiscalYear;
		entry.issueDate = Objects.requireNonNull(date, "date");
		entry.kind = kind.code();
		entry.description = description.length() > DESCRIPTION_MAX_LENGTH
				? description.substring(0, DESCRIPTION_MAX_LENGTH - 1) + "…" : description;
		entry.sourceKind = origin.source() == null ? null : origin.source().kind().code();
		entry.sourceId = origin.source() == null ? null : origin.source().id();
		entry.settlementId = origin.settlementId();
		entry.reversesId = origin.reverses();
		entry.createdAt = now.truncatedTo(ChronoUnit.MICROS);
		for (int i = 0; i < amounts.size(); i++) {
			entry.lines.add(new JournalEntryLine(tenantId, i, amounts.get(i)));
		}
		return entry;
	}

	public static boolean isBalanced(List<Amount> amounts) {
		return amounts.stream().map(Amount::signed).reduce(Money.zero(Money.EUR), Money::plus).isZero();
	}

	public UUID id() {
		return id;
	}

	public String number() {
		return number;
	}

	public LocalDate date() {
		return issueDate;
	}

	public Kind kind() {
		return Kind.valueOf(kind.toUpperCase(Locale.ROOT));
	}

	public String description() {
		return description;
	}

	public Optional<Source> source() {
		return sourceId == null ? Optional.empty()
				: Optional.of(new Source(Source.Kind.valueOf(sourceKind.toUpperCase(Locale.ROOT)), sourceId));
	}

	/** El cobro o el pago que contabiliza; vacío si es la propia factura. */
	public Optional<UUID> settlementId() {
		return Optional.ofNullable(settlementId);
	}

	public Optional<UUID> reverses() {
		return Optional.ofNullable(reversesId);
	}

	public Instant createdAt() {
		return createdAt;
	}

	public List<Amount> amounts() {
		return lines.stream()
			.sorted(Comparator.comparingInt(JournalEntryLine::position))
			.map(JournalEntryLine::amount)
			.toList();
	}

	public Money total() {
		return amounts().stream().map(Amount::debit).reduce(Money.zero(Money.EUR), Money::plus);
	}

	public enum Kind {

		MANUAL, AUTOMATIC, REVERSAL, REGULARIZATION, CLOSING, OPENING;

		public String code() {
			return name().toLowerCase(Locale.ROOT);
		}

	}

	/** Factura de la que sale un asiento. */
	public record Source(Kind kind, UUID id) {

		public enum Kind {

			INVOICE, SUPPLIER_INVOICE;

			public String code() {
				return name().toLowerCase(Locale.ROOT);
			}

		}

	}

	/** De dónde sale el asiento: una factura, uno de sus cobros o pagos, u otro asiento al que anula. */
	public record Origin(Source source, UUID settlementId, UUID reverses) {

		public static final Origin NONE = new Origin(null, null, null);

		/** El que anula ese asiento. Conserva su origen. */
		public static Origin reversalOf(JournalEntry entry) {
			return new Origin(entry.source().orElse(null), entry.settlementId, entry.id);
		}

	}

}
