package com.norte.invoicing.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.norte.shared.domain.pricing.DocumentCalculator.TaxLine;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import com.norte.shared.domain.pricing.LineData;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.payment.PaymentTerms.Due;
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

/**
 * Factura emitida o en borrador (paso 1.13). Mientras es borrador se cambia entera; al emitirse recibe número, copia
 * del cliente, desglose, vencimientos y huella, y desde entonces es <b>inmutable</b> (la base de datos lo garantiza con
 * triggers). Solo cambian después su cobro, su envío y su PDF. Los errores se corrigen con una rectificativa.
 */
@Entity
@Table(schema = "invoicing", name = "invoice")
public class Invoice {

	public static final int MAX_LINES = 200;

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false)
	private String status;

	@Column(name = "series_id", nullable = false)
	private UUID seriesId;

	@Column(name = "fiscal_year")
	private Integer fiscalYear;

	private Integer number;

	@Column(name = "full_number")
	private String fullNumber;

	@Column(name = "issue_date", nullable = false)
	private LocalDate issueDate;

	@Column(name = "customer_id", nullable = false)
	private UUID customerId;

	@Column(name = "customer_name")
	private String customerName;

	@Column(name = "customer_tax_id")
	private String customerTaxId;

	@Column(name = "customer_address_line1")
	private String customerAddressLine1;

	@Column(name = "customer_address_line2")
	private String customerAddressLine2;

	@Column(name = "customer_postal_code")
	private String customerPostalCode;

	@Column(name = "customer_city")
	private String customerCity;

	@Column(name = "customer_province")
	private String customerProvince;

	@Column(name = "customer_country")
	private String customerCountry;

	@Column(name = "customer_email")
	private String customerEmail;

	@Column(name = "payment_method_id")
	private UUID paymentMethodId;

	@Column(name = "payment_method_name")
	private String paymentMethodName;

	@Column(name = "withholding_tax_type_id")
	private UUID withholdingTaxTypeId;

	@Column(name = "equivalence_surcharge", nullable = false)
	private boolean equivalenceSurcharge;

	private String notes;

	@Column(name = "base_total", nullable = false, precision = 19, scale = 2)
	private BigDecimal baseTotal = BigDecimal.ZERO;

	@Column(name = "vat_total", nullable = false, precision = 19, scale = 2)
	private BigDecimal vatTotal = BigDecimal.ZERO;

	@Column(name = "surcharge_total", nullable = false, precision = 19, scale = 2)
	private BigDecimal surchargeTotal = BigDecimal.ZERO;

	@Column(name = "withholding_total", nullable = false, precision = 19, scale = 2)
	private BigDecimal withholdingTotal = BigDecimal.ZERO;

	@Column(nullable = false, precision = 19, scale = 2)
	private BigDecimal total = BigDecimal.ZERO;

	@Column(name = "paid_total", nullable = false, precision = 19, scale = 2)
	private BigDecimal paidTotal = BigDecimal.ZERO;

	@Column(name = "rectifies_id")
	private UUID rectifiesId;

	private String hash;

	@Column(name = "previous_hash")
	private String previousHash;

	@Column(name = "submission_status")
	private String submissionStatus;

	@Column(name = "pdf_path")
	private String pdfPath;

	@Column(name = "issued_at")
	private Instant issuedAt;

	@Column(name = "sent_at")
	private Instant sentAt;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@OptimisticLock(excluded = true)
	@JoinColumn(name = "invoice_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<InvoiceLine> lines = new ArrayList<>();

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@OptimisticLock(excluded = true)
	@JoinColumn(name = "invoice_id", nullable = false, updatable = false)
	private List<InvoiceTax> taxes = new ArrayList<>();

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@OptimisticLock(excluded = true)
	@JoinColumn(name = "invoice_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<InvoiceDue> dues = new ArrayList<>();

	protected Invoice() {
	}

	public static Invoice draft(UUID tenantId, Draft draft, Instant now) {
		var invoice = new Invoice();
		invoice.id = UUID.randomUUID();
		invoice.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		invoice.status = Status.DRAFT.code();
		invoice.createdAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
		invoice.apply(draft, now);
		return invoice;
	}

	/** Sustituye todo el borrador. */
	public void revise(Draft draft, Instant now) {
		requireDraft();
		apply(draft, now);
	}

	private void apply(Draft draft, Instant now) {
		Objects.requireNonNull(draft, "draft");
		if (draft.lines().size() > MAX_LINES) {
			throw new IllegalArgumentException("An invoice has at most " + MAX_LINES + " lines");
		}
		this.seriesId = Objects.requireNonNull(draft.seriesId(), "seriesId");
		this.issueDate = Objects.requireNonNull(draft.issueDate(), "issueDate");
		this.customerId = Objects.requireNonNull(draft.customerId(), "customerId");
		this.paymentMethodId = draft.paymentMethodId();
		this.withholdingTaxTypeId = draft.withholdingTaxTypeId();
		this.equivalenceSurcharge = draft.equivalenceSurcharge();
		this.notes = draft.notes();
		this.lines.clear();
		for (int i = 0; i < draft.lines().size(); i++) {
			this.lines.add(new InvoiceLine(tenantId, i, draft.lines().get(i)));
		}
		setTotals(draft.totals());
		this.updatedAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
	}

	/**
	 * Primer paso de la emisión, aún como borrador: congela las líneas con los porcentajes definitivos y guarda el
	 * desglose y los vencimientos. Va antes de {@link #markIssued}, porque la base de datos ya no deja tocarlos después.
	 */
	public void freeze(List<LineData> frozenLines, Totals totals, List<Due> schedule) {
		requireDraft();
		if (frozenLines.isEmpty()) {
			throw new IllegalStateException("An invoice without lines cannot be issued");
		}
		this.lines.clear();
		for (int i = 0; i < frozenLines.size(); i++) {
			this.lines.add(new InvoiceLine(tenantId, i, frozenLines.get(i)));
		}
		setTotals(totals);
		this.taxes.clear();
		totals.taxes().forEach(line -> this.taxes.add(new InvoiceTax(tenantId, line)));
		this.dues.clear();
		for (int i = 0; i < schedule.size(); i++) {
			this.dues.add(new InvoiceDue(tenantId, i, schedule.get(i)));
		}
	}

	/** Segundo paso de la emisión: número, copia del cliente, huella. Desde aquí, inmutable. */
	public void markIssued(Issue issue) {
		requireDraft();
		Objects.requireNonNull(issue, "issue");
		this.fiscalYear = issue.fiscalYear();
		this.number = issue.number();
		this.fullNumber = issue.fullNumber();
		Customer customer = issue.customer();
		this.customerName = customer.name();
		this.customerTaxId = customer.taxId();
		this.customerAddressLine1 = customer.addressLine1();
		this.customerAddressLine2 = customer.addressLine2();
		this.customerPostalCode = customer.postalCode();
		this.customerCity = customer.city();
		this.customerProvince = customer.province();
		this.customerCountry = customer.country();
		this.customerEmail = customer.email();
		this.paymentMethodId = issue.paymentMethodId();
		this.paymentMethodName = issue.paymentMethodName();
		this.hash = issue.hash();
		this.previousHash = issue.previousHash();
		this.issuedAt = issue.at().truncatedTo(ChronoUnit.MICROS);
		this.updatedAt = this.issuedAt;
		this.status = Status.ISSUED.code();
	}

	/** Suma un cobro. No puede pasar del total pendiente. */
	public void collect(Money amount, Instant now) {
		requireIssued();
		if (!amount.isPositive() || !amount.isRounded()) {
			throw new IllegalArgumentException("A payment must be a positive amount in cents");
		}
		if (amount.isGreaterThan(outstanding())) {
			throw new IllegalArgumentException("A payment cannot exceed the outstanding amount");
		}
		this.paidTotal = paidTotal.add(amount.amount()).setScale(2);
		this.updatedAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	/** Deshace un cobro registrado por error. */
	public void uncollect(Money amount, Instant now) {
		requireIssued();
		BigDecimal paid = paidTotal.subtract(amount.amount());
		if (paid.signum() < 0) {
			throw new IllegalArgumentException("Cannot remove more than what was collected");
		}
		this.paidTotal = paid.setScale(2);
		this.updatedAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	public void markSent(Instant now) {
		requireIssued();
		this.sentAt = now.truncatedTo(ChronoUnit.MICROS);
		this.updatedAt = this.sentAt;
	}

	public void attachPdf(String path) {
		requireIssued();
		this.pdfPath = Objects.requireNonNull(path, "path");
	}

	private void setTotals(Totals totals) {
		this.baseTotal = totals.base().amount().setScale(2);
		this.vatTotal = totals.vat().amount().setScale(2);
		this.surchargeTotal = totals.surcharge().amount().setScale(2);
		this.withholdingTotal = totals.withholding().amount().setScale(2);
		this.total = totals.total().amount().setScale(2);
	}

	private void requireDraft() {
		if (status() != Status.DRAFT) {
			throw new ConflictException("invoice.not_draft", "La factura ya está emitida y no se puede cambiar");
		}
	}

	private void requireIssued() {
		if (status() != Status.ISSUED) {
			throw new ConflictException("invoice.not_issued", "La factura todavía es un borrador");
		}
	}

	public UUID id() {
		return id;
	}

	public UUID tenantId() {
		return tenantId;
	}

	public Status status() {
		return Status.fromCode(status);
	}

	public UUID seriesId() {
		return seriesId;
	}

	public Optional<String> fullNumber() {
		return Optional.ofNullable(fullNumber);
	}

	public LocalDate issueDate() {
		return issueDate;
	}

	public UUID customerId() {
		return customerId;
	}

	/** Copia del cliente; solo en una factura emitida. */
	public Optional<Customer> customer() {
		return customerName == null ? Optional.empty()
				: Optional.of(new Customer(customerName, customerTaxId, customerAddressLine1, customerAddressLine2,
						customerPostalCode, customerCity, customerProvince, customerCountry, customerEmail));
	}

	public Optional<UUID> paymentMethodId() {
		return Optional.ofNullable(paymentMethodId);
	}

	public Optional<String> paymentMethodName() {
		return Optional.ofNullable(paymentMethodName);
	}

	public Optional<UUID> withholdingTaxTypeId() {
		return Optional.ofNullable(withholdingTaxTypeId);
	}

	public boolean equivalenceSurcharge() {
		return equivalenceSurcharge;
	}

	public Optional<String> notes() {
		return Optional.ofNullable(notes);
	}

	public List<LineData> lines() {
		return lines.stream().sorted(Comparator.comparingInt(InvoiceLine::position)).map(InvoiceLine::data).toList();
	}

	/** Desglose guardado; vacío en un borrador (que lo calcula al vuelo). */
	public List<TaxLine> storedTaxes() {
		return taxes.stream().map(InvoiceTax::toTaxLine).toList();
	}

	public List<Due> dues() {
		return dues.stream().sorted(Comparator.comparingInt(InvoiceDue::position)).map(InvoiceDue::toDue).toList();
	}

	public Money base() {
		return euros(baseTotal);
	}

	public Money vat() {
		return euros(vatTotal);
	}

	public Money surcharge() {
		return euros(surchargeTotal);
	}

	public Money withholding() {
		return euros(withholdingTotal);
	}

	public Money total() {
		return euros(total);
	}

	public Money paid() {
		return euros(paidTotal);
	}

	public Money outstanding() {
		return total().minus(paid());
	}

	/**
	 * Primer vencimiento que lo cobrado aún no cubre: los cobros se aplican a los vencimientos por orden. Vacío si es un
	 * borrador o ya está cobrada.
	 */
	public Optional<Due> nextDue() {
		if (status() != Status.ISSUED || paymentStatus() == PaymentStatus.PAID) {
			return Optional.empty();
		}
		BigDecimal covered = BigDecimal.ZERO;
		for (Due due : dues()) {
			covered = covered.add(due.amount().amount());
			if (covered.compareTo(paidTotal) > 0) {
				return Optional.of(due);
			}
		}
		return Optional.empty();
	}

	/** Emitida, con algo pendiente y un vencimiento sin cubrir anterior a {@code today}. */
	public boolean isOverdue(LocalDate today) {
		return nextDue().filter(due -> due.date().isBefore(today)).isPresent();
	}

	/** Sin cobrar, cobrada en parte o cobrada. Un total cero o negativo (rectificativa) cuenta como cobrado. */
	public PaymentStatus paymentStatus() {
		if (paidTotal.compareTo(total) >= 0) {
			return PaymentStatus.PAID;
		}
		return paidTotal.signum() > 0 ? PaymentStatus.PARTIAL : PaymentStatus.UNPAID;
	}

	public Optional<String> hash() {
		return Optional.ofNullable(hash);
	}

	public Optional<String> previousHash() {
		return Optional.ofNullable(previousHash);
	}

	public Optional<String> pdfPath() {
		return Optional.ofNullable(pdfPath);
	}

	public Optional<Instant> issuedAt() {
		return Optional.ofNullable(issuedAt);
	}

	public Optional<Instant> sentAt() {
		return Optional.ofNullable(sentAt);
	}

	public Optional<Integer> fiscalYear() {
		return Optional.ofNullable(fiscalYear);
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

	private static Money euros(BigDecimal amount) {
		return Money.of(amount, Money.EUR);
	}

	public enum Status {

		DRAFT("draft"), ISSUED("issued");

		private final String code;

		Status(String code) {
			this.code = code;
		}

		public String code() {
			return code;
		}

		public static Status fromCode(String code) {
			for (Status status : values()) {
				if (status.code.equals(code)) {
					return status;
				}
			}
			throw new IllegalArgumentException("Unknown invoice status: " + code);
		}

	}

	public enum PaymentStatus {

		UNPAID, PARTIAL, PAID

	}

	/**
	 * Lo que el usuario edita de un borrador, ya validado, con las líneas calculadas y sus totales.
	 * @param paymentMethodId {@code null}: la de la empresa o la por defecto, al emitir
	 */
	public record Draft(UUID seriesId, LocalDate issueDate, UUID customerId, UUID paymentMethodId,
			UUID withholdingTaxTypeId, boolean equivalenceSurcharge, String notes, List<LineData> lines,
			Totals totals) {

		public Draft {
			lines = List.copyOf(lines);
		}

	}

	/** Copia de los datos del cliente que van en la factura emitida. */
	public record Customer(String name, String taxId, String addressLine1, String addressLine2, String postalCode,
			String city, String province, String country, String email) {
	}

	/** Lo que la emisión añade a la factura. */
	public record Issue(int fiscalYear, int number, String fullNumber, Customer customer, UUID paymentMethodId,
			String paymentMethodName, String hash, String previousHash, Instant at) {
	}

}
