package com.norte.purchasing.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import com.norte.parties.Customers;
import com.norte.parties.Customers.Customer;
import com.norte.purchasing.SupplierInvoiceRegistered;
import com.norte.purchasing.SupplierInvoiceVoided;
import com.norte.purchasing.SupplierInvoices;
import com.norte.purchasing.SupplierPaymentsChanged;
import com.norte.purchasing.application.PurchaseDocuments.Valid;
import com.norte.purchasing.domain.PurchaseOrder;
import com.norte.purchasing.domain.PurchaseOrderRepository;
import com.norte.purchasing.domain.SupplierInvoice;
import com.norte.purchasing.domain.SupplierInvoice.Details;
import com.norte.purchasing.domain.SupplierInvoice.Status;
import com.norte.purchasing.domain.SupplierInvoiceRepository;
import com.norte.purchasing.domain.SupplierPayment;
import com.norte.purchasing.domain.SupplierPaymentRepository;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.documents.DocumentLists;
import com.norte.shared.application.documents.DocumentNumbering;
import com.norte.shared.application.documents.PostedInvoices.PostedInvoice;
import com.norte.shared.application.documents.PostedInvoices.Settlement;
import com.norte.shared.application.payment.PaymentMethodService;
import com.norte.shared.application.payment.PaymentMethodService.PaymentMethodView;
import com.norte.shared.application.pricing.LinePricing;
import com.norte.shared.application.pricing.LinePricing.LineInput;
import com.norte.shared.application.tax.TaxTypeService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;
import com.norte.shared.domain.payment.PaymentMethod.Means;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import com.norte.shared.domain.tax.TaxRatePeriod;
import com.norte.shared.domain.tax.TaxType;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Facturas de proveedor y sus pagos (paso 4.2). */
@Service
public class SupplierInvoiceService implements SupplierInvoices {

	private static final UUID NO_INVOICE = new UUID(0, 0);

	private final SupplierInvoiceRepository invoices;

	private final SupplierPaymentRepository payments;

	private final PurchaseOrderRepository orders;

	private final PurchaseDocuments documents;

	private final LinePricing pricing;

	private final TaxTypeService taxTypes;

	private final PaymentMethodService paymentMethods;

	private final Customers parties;

	private final DocumentNumbering numbering;

	private final ApplicationEventPublisher publisher;

	private final Clock clock;

	SupplierInvoiceService(SupplierInvoiceRepository invoices, SupplierPaymentRepository payments,
			PurchaseOrderRepository orders, PurchaseDocuments documents, LinePricing pricing, TaxTypeService taxTypes,
			PaymentMethodService paymentMethods, Customers parties, DocumentNumbering numbering,
			ApplicationEventPublisher publisher, Clock clock) {
		this.invoices = invoices;
		this.payments = payments;
		this.orders = orders;
		this.documents = documents;
		this.pricing = pricing;
		this.taxTypes = taxTypes;
		this.paymentMethods = paymentMethods;
		this.parties = parties;
		this.numbering = numbering;
		this.publisher = publisher;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public Window<SupplierInvoice> list(Filter filter, String query, UUID supplierId, int limit,
			ScrollPosition position) {
		Specification<SupplierInvoice> spec = filter.matching()
			.and(DocumentLists.containing(query, "number", "supplierNumber", "partyName"))
			.and(DocumentLists.with("partyId", supplierId));
		Window<SupplierInvoice> window = invoices.findBy(spec,
				q -> q.sortBy(DocumentLists.ORDER).limit(limit).scroll(position));
		// El listado calcula fuera de la transacción si están vencidas.
		window.forEach(SupplierInvoice::dues);
		return window;
	}

	@Transactional(readOnly = true)
	public SupplierInvoiceView get(UUID id) {
		return view(load(id));
	}

	@Transactional
	public SupplierInvoiceView create(SupplierInvoiceInput input) {
		Details details = validate(input, NO_INVOICE);
		String number = numbering.next(DocumentNumbering.Prefix.FP, details.header().issueDate());
		return view(invoices
			.saveAndFlush(SupplierInvoice.draft(TenantContext.requireTenantId(), number, details, clock.instant())));
	}

	@Transactional
	public SupplierInvoiceView update(UUID id, SupplierInvoiceInput input, long expectedVersion) {
		SupplierInvoice invoice = loadDraft(id);
		StaleVersionException.check(expectedVersion, invoice.version());
		invoice.update(validate(input, id), clock.instant());
		return view(invoices.saveAndFlush(invoice));
	}

	@Transactional
	public void delete(UUID id) {
		invoices.delete(loadDraft(id));
	}

	/** Pasa a ser deuda, con sus vencimientos, y publica {@link SupplierInvoiceRegistered}. */
	@Transactional
	public SupplierInvoiceView register(UUID id, long expectedVersion) {
		SupplierInvoice invoice = loadDraft(id);
		StaleVersionException.check(expectedVersion, invoice.version());
		PaymentMethodView method = paymentMethods.resolve(invoice.paymentMethodId()
			.or(() -> parties.find(invoice.partyId()).flatMap(Customer::paymentMethodId)));
		invoice.register(method.method().id(), method.terms().schedule(invoice.issueDate(), invoice.total()),
				clock.instant());
		SupplierInvoice saved = invoices.saveAndFlush(invoice);
		publisher.publishEvent(new SupplierInvoiceRegistered(saved.tenantId(), saved.id(), saved.number()));
		return view(saved);
	}

	@Transactional
	public SupplierInvoiceView voidInvoice(UUID id, long expectedVersion) {
		SupplierInvoice invoice = loadRegistered(id);
		StaleVersionException.check(expectedVersion, invoice.version());
		if (invoice.paid().isPositive()) {
			throw new ConflictException("supplier_invoice.paid", "La factura tiene pagos: quítalos antes de anularla");
		}
		invoice.voidIt(clock.instant());
		SupplierInvoice saved = invoices.saveAndFlush(invoice);
		publisher.publishEvent(new SupplierInvoiceVoided(saved.tenantId(), saved.id(), saved.number()));
		return view(saved);
	}

	// --- Pagos ---

	@Transactional
	public SupplierInvoiceView pay(UUID id, LocalDate paidOn, BigDecimal amount, UUID paymentMethodId, String note) {
		addPayment(id, paidOn, amount, paymentMethodId, note);
		return get(id);
	}

	private SupplierPayment addPayment(UUID id, LocalDate paidOn, BigDecimal rawAmount, UUID paymentMethodId,
			String rawNote) {
		SupplierInvoice invoice = loadRegistered(id);
		var check = new Violations();
		var valid = paymentMethods.validateSettlement(check, paidOn, invoice.issueDate(), rawAmount,
				invoice.outstanding(), paymentMethodId, rawNote);
		check.throwIfAny();
		Instant now = clock.instant();
		invoice.pay(valid.amount(), now);
		SupplierInvoice saved = invoices.saveAndFlush(invoice);
		SupplierPayment payment = payments
			.saveAndFlush(new SupplierPayment(saved, paidOn, valid.amount(), paymentMethodId, valid.note(), now));
		publisher.publishEvent(new SupplierPaymentsChanged(saved.tenantId(), saved.id()));
		return payment;
	}

	@Transactional
	public SupplierInvoiceView removePayment(UUID id, UUID paymentId) {
		SupplierInvoice invoice = load(id);
		SupplierPayment payment = payments.findByIdAndInvoiceId(paymentId, id)
			.orElseThrow(() -> new NotFoundException("payment.not_found", "No existe el pago"));
		invoice.unpay(payment.amount(), clock.instant());
		SupplierInvoice saved = invoices.saveAndFlush(invoice);
		payments.delete(payment);
		payments.flush();
		publisher.publishEvent(new SupplierPaymentsChanged(saved.tenantId(), saved.id()));
		return view(saved);
	}

	// --- Para tesorería y contabilidad ---

	@Override
	@Transactional(readOnly = true)
	public Optional<PostedInvoice> find(UUID invoiceId) {
		return invoices.findById(invoiceId)
			.filter(invoice -> invoice.status() == Status.REGISTERED)
			.map(invoice -> new PostedInvoice(invoice.id(), invoice.number(), invoice.supplierNumber(),
					invoice.partyId(), invoice.partyName(), invoice.issueDate(), invoice.lines(),
					totals(invoice).taxes(), invoice.total(), invoice.dues(),
					payments.findByInvoiceIdOrderByPaidOnAscCreatedAtAsc(invoiceId)
						.stream()
						.map(payment -> new Settlement(payment.id(), payment.paidOn(), payment.amount(),
								paymentMethods.meansOf(payment.paymentMethodId().orElse(null)).orElse(null)))
						.toList(),
					paymentMethods.meansOf(invoice.paymentMethodId().orElse(null)).orElse(Means.OTHER)));
	}

	@Override
	@Transactional(readOnly = true)
	public List<UUID> ids() {
		return invoices.findRegisteredIds();
	}

	@Override
	@Transactional
	public UUID settle(UUID invoiceId, LocalDate date, Money amount, UUID paymentMethodId, String note) {
		return addPayment(invoiceId, date, amount.amount(), paymentMethodId, note).id();
	}

	@Override
	@Transactional
	public void unsettle(UUID invoiceId, UUID settlementId) {
		removePayment(invoiceId, settlementId);
	}

	// --- Apoyo ---

	private SupplierInvoice load(UUID id) {
		return invoices.findById(id)
			.orElseThrow(() -> new NotFoundException("supplier_invoice.not_found", "No existe la factura"));
	}

	private SupplierInvoice loadDraft(UUID id) {
		SupplierInvoice invoice = load(id);
		if (invoice.status() != Status.DRAFT) {
			throw new ConflictException("supplier_invoice.not_draft", "La factura ya está registrada");
		}
		return invoice;
	}

	private SupplierInvoice loadRegistered(UUID id) {
		SupplierInvoice invoice = load(id);
		if (invoice.status() != Status.REGISTERED) {
			throw new ConflictException("supplier_invoice.not_registered", "La factura no está registrada");
		}
		return invoice;
	}

	private Totals totals(SupplierInvoice invoice) {
		return LinePricing.totals(invoice.lines(), false, invoice.withholdingRate());
	}

	private SupplierInvoiceView view(SupplierInvoice invoice) {
		invoice.dues();
		return new SupplierInvoiceView(invoice, totals(invoice),
				payments.findByInvoiceIdOrderByPaidOnAscCreatedAtAsc(invoice.id()),
				invoice.purchaseOrderId().flatMap(orders::findById).orElse(null));
	}

	private Details validate(SupplierInvoiceInput input, UUID id) {
		var check = new Violations();
		String supplierNumber = check.required("supplierNumber", input.supplierNumber(), 60);
		if (input.purchaseOrderId() != null && orders.findById(input.purchaseOrderId())
			.filter(order -> order.partyId().equals(input.supplierId()))
			.isEmpty()) {
			check.add("purchaseOrderId", "supplier_invoice.order.invalid", "El pedido no existe o es de otro proveedor.");
		}
		if (input.paymentMethodId() != null && !paymentMethods.exists(input.paymentMethodId())) {
			check.add("paymentMethodId", "payment_method.not_found", "No existe esa forma de pago.");
		}
		Percentage withholding = null;
		if (input.withholdingTaxTypeId() != null) {
			withholding = taxTypes.exists(input.withholdingTaxTypeId(), TaxType.Kind.WITHHOLDING)
					&& input.issueDate() != null
							? taxTypes.rateOn(input.withholdingTaxTypeId(), input.issueDate())
								.map(TaxRatePeriod.Rate::rate)
								.orElse(null)
							: null;
			if (withholding == null && input.issueDate() != null) {
				check.add("withholdingTaxTypeId", "invoice.withholding.invalid",
						"Tiene que ser un tipo de retención con porcentaje vigente en la fecha de la factura.");
			}
		}
		Optional<Valid> valid = documents.validate(check, "issueDate", input.supplierId(), input.issueDate(),
				withholding == null ? null : input.withholdingTaxTypeId(), input.notes(), input.lines());
		check.throwIfAny();
		if (invoices.existsNumber(input.supplierId(), supplierNumber, id)) {
			throw new ConflictException("supplier_invoice.number.duplicate",
					"Ya tienes la factura " + supplierNumber + " de este proveedor");
		}
		Valid document = valid.orElseThrow();
		return new Details(document.header(), supplierNumber, input.purchaseOrderId(), input.paymentMethodId(),
				input.withholdingTaxTypeId(), withholding, document.priced().lines(), document.priced().totals());
	}

	/** Qué facturas lista. */
	public enum Filter {

		ALL, DRAFT, UNPAID, PAID, VOIDED;

		public static Optional<Filter> fromParameter(String parameter) {
			return Stream.of(values()).filter(value -> value.name().toLowerCase(Locale.ROOT).equals(parameter)).findFirst();
		}

		Specification<SupplierInvoice> matching() {
			Specification<SupplierInvoice> registered = DocumentLists.with("status", Status.REGISTERED.code());
			return switch (this) {
				case ALL -> Specification.unrestricted();
				case DRAFT -> DocumentLists.with("status", Status.DRAFT.code());
				case UNPAID -> registered
					.and((root, criteria, cb) -> cb.lessThan(root.get("paidTotal"), root.<BigDecimal>get("total")));
				case PAID -> registered
					.and((root, criteria, cb) -> cb.equal(root.get("paidTotal"), root.get("total")));
				case VOIDED -> DocumentLists.with("status", Status.VOIDED.code());
			};
		}

	}

	/** Una factura tal como llega, sin validar. */
	public record SupplierInvoiceInput(UUID supplierId, String supplierNumber, LocalDate issueDate,
			UUID purchaseOrderId, UUID paymentMethodId, UUID withholdingTaxTypeId, String notes,
			List<LineInput> lines) {
	}

	/** @param order pedido del que viene, o {@code null} */
	public record SupplierInvoiceView(SupplierInvoice invoice, Totals totals, List<SupplierPayment> payments,
			PurchaseOrder order) {
	}

}
