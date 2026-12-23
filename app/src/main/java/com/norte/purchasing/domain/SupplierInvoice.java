package com.norte.purchasing.domain;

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
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.payment.DueSchedule;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import com.norte.shared.domain.pricing.CommercialDocument;
import com.norte.shared.domain.pricing.CommercialDocument.Header;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import com.norte.shared.domain.pricing.LineData;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.hibernate.annotations.OptimisticLock;

/**
 * Factura de proveedor (paso 4.2): borrador, registrada (cuenta como deuda y ya no cambia) y, si el registro estaba mal,
 * anulada.
 */
@Entity
@Table(schema = "purchasing", name = "supplier_invoice")
public class SupplierInvoice extends CommercialDocument {

	@Column(nullable = false)
	private String status;

	@Column(name = "supplier_number", nullable = false, length = 60)
	private String supplierNumber;

	@Column(name = "purchase_order_id")
	private UUID purchaseOrderId;

	@Column(name = "payment_method_id")
	private UUID paymentMethodId;

	@Column(name = "withholding_tax_type_id")
	private UUID withholdingTaxTypeId;

	@Column(name = "withholding_rate", precision = 7, scale = 4)
	private BigDecimal withholdingRate;

	@Column(name = "total_withholding", nullable = false, precision = 19, scale = 2)
	private BigDecimal totalWithholding;

	@Column(name = "paid_total", nullable = false, precision = 19, scale = 2)
	private BigDecimal paidTotal = BigDecimal.ZERO;

	@Column(name = "registered_at")
	private Instant registeredAt;

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@OptimisticLock(excluded = true)
	@JoinColumn(name = "invoice_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<SupplierInvoiceLine> lines = new ArrayList<>();

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@OptimisticLock(excluded = true)
	@JoinColumn(name = "invoice_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<SupplierInvoiceDue> dues = new ArrayList<>();

	protected SupplierInvoice() {
	}

	private SupplierInvoice(UUID tenantId, String number, Details details, Instant now) {
		super(tenantId, number, details.header(), details.totals(), now);
	}

	public static SupplierInvoice draft(UUID tenantId, String number, Details details, Instant now) {
		var invoice = new SupplierInvoice(tenantId, number, details, now);
		invoice.status = Status.DRAFT.code();
		invoice.apply(details);
		return invoice;
	}

	public void update(Details details, Instant now) {
		require(Status.DRAFT);
		revise(details.header(), details.totals(), now);
		apply(details);
	}

	private void apply(Details details) {
		this.supplierNumber = Objects.requireNonNull(details.supplierNumber(), "supplierNumber");
		this.purchaseOrderId = details.purchaseOrderId();
		this.paymentMethodId = details.paymentMethodId();
		this.withholdingTaxTypeId = details.withholdingTaxTypeId();
		this.withholdingRate = details.withholdingRate() == null ? null : details.withholdingRate().value();
		this.totalWithholding = details.totals().withholding().rounded().amount();
		this.lines.clear();
		for (int i = 0; i < details.lines().size(); i++) {
			this.lines.add(new SupplierInvoiceLine(tenantId(), i, details.lines().get(i)));
		}
	}

	/** Pasa a ser deuda: sus datos ya no cambian. */
	public void register(UUID paymentMethodId, List<Due> dues, Instant now) {
		require(Status.DRAFT);
		this.status = Status.REGISTERED.code();
		this.paymentMethodId = paymentMethodId;
		this.registeredAt = now.truncatedTo(ChronoUnit.MICROS);
		for (int i = 0; i < dues.size(); i++) {
			this.dues.add(new SupplierInvoiceDue(tenantId(), i, dues.get(i)));
		}
		touch(now);
	}

	public void voidIt(Instant now) {
		require(Status.REGISTERED);
		if (paidTotal.signum() > 0) {
			throw new IllegalStateException("The invoice has payments");
		}
		this.status = Status.VOIDED.code();
		touch(now);
	}

	public void pay(Money amount, Instant now) {
		require(Status.REGISTERED);
		if (!amount.isPositive() || !amount.isRounded() || amount.isGreaterThan(outstanding())) {
			throw new IllegalArgumentException("A payment must be positive, in cents and within the outstanding amount");
		}
		this.paidTotal = paidTotal.add(amount.amount());
		touch(now);
	}

	public void unpay(Money amount, Instant now) {
		require(Status.REGISTERED);
		this.paidTotal = paidTotal.subtract(amount.amount());
		if (paidTotal.signum() < 0) {
			throw new IllegalArgumentException("Cannot remove more than what was paid");
		}
		touch(now);
	}

	private void require(Status expected) {
		if (status() != expected) {
			throw new IllegalStateException("The invoice is " + status());
		}
	}

	public Status status() {
		return Status.valueOf(status.toUpperCase(Locale.ROOT));
	}

	public String supplierNumber() {
		return supplierNumber;
	}

	public Optional<UUID> purchaseOrderId() {
		return Optional.ofNullable(purchaseOrderId);
	}

	public Optional<UUID> paymentMethodId() {
		return Optional.ofNullable(paymentMethodId);
	}

	public Optional<UUID> withholdingTaxTypeId() {
		return Optional.ofNullable(withholdingTaxTypeId);
	}

	public Optional<Percentage> withholdingRate() {
		return Optional.ofNullable(withholdingRate).map(Percentage::new);
	}

	public Money paid() {
		return Money.of(paidTotal, Money.EUR);
	}

	/** Lo que se debe; cero en un borrador o una anulada. */
	public Money outstanding() {
		return status() == Status.REGISTERED ? total().minus(paid()) : Money.zero(Money.EUR);
	}

	public Optional<Instant> registeredAt() {
		return Optional.ofNullable(registeredAt);
	}

	public List<LineData> lines() {
		return lines.stream().sorted(Comparator.comparingInt(SupplierInvoiceLine::position)).map(SupplierInvoiceLine::data)
			.toList();
	}

	public List<Due> dues() {
		return dues.stream().sorted(Comparator.comparingInt(SupplierInvoiceDue::position)).map(SupplierInvoiceDue::toDue)
			.toList();
	}

	/** El primer vencimiento sin pagar. */
	public Optional<Due> nextDue() {
		return status() == Status.REGISTERED ? new DueSchedule(dues(), paid()).next() : Optional.empty();
	}

	public boolean isOverdue(LocalDate today) {
		return nextDue().filter(due -> due.date().isBefore(today)).isPresent();
	}

	public enum Status {

		DRAFT, REGISTERED, VOIDED;

		public String code() {
			return name().toLowerCase(Locale.ROOT);
		}

	}

	/** Lo que se escribe en el formulario, ya validado y calculado. */
	public record Details(Header header, String supplierNumber, UUID purchaseOrderId, UUID paymentMethodId,
			UUID withholdingTaxTypeId, Percentage withholdingRate, List<LineData> lines, Totals totals) {
	}

}
