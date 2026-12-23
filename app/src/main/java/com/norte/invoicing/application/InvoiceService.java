package com.norte.invoicing.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.norte.invoicing.InvoiceIssued;
import com.norte.invoicing.domain.Invoice;
import com.norte.invoicing.domain.Invoice.Customer;
import com.norte.invoicing.domain.Invoice.Draft;
import com.norte.invoicing.domain.Invoice.Issue;
import com.norte.shared.domain.pricing.DocumentCalculator;
import com.norte.invoicing.domain.InvoiceEvent;
import com.norte.invoicing.domain.InvoiceEventRepository;
import com.norte.shared.domain.pricing.LineData;
import com.norte.invoicing.domain.InvoiceNumbering;
import com.norte.invoicing.domain.InvoicePayment;
import com.norte.invoicing.domain.InvoicePaymentRepository;
import com.norte.invoicing.domain.InvoiceRepository;
import com.norte.invoicing.domain.InvoiceSeries;
import com.norte.invoicing.domain.InvoiceSeriesRepository;
import com.norte.shared.domain.error.ConflictException;
import com.norte.parties.Customers;
import com.norte.shared.application.CurrentUser;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.documents.DocumentPdf;
import com.norte.shared.application.files.FilePath;
import com.norte.shared.application.files.FileStorage;
import com.norte.shared.application.payment.PaymentMethodService;
import com.norte.shared.application.payment.PaymentMethodService.PaymentMethodView;
import com.norte.shared.application.pricing.LinePricing;
import com.norte.shared.application.pricing.LinePricing.LineInput;
import com.norte.shared.application.pricing.LinePricing.Priced;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.tax.TaxTypeService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;
import com.norte.shared.domain.error.ValidationException;
import com.norte.shared.domain.payment.PaymentTerms;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import com.norte.shared.domain.tax.TaxType;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Facturas (pasos 1.13 a 1.17): borradores, emisión con número, PDF y huella, y cobros. Lo que se emite ya no cambia.
 */
@Service
public class InvoiceService {

	/** Por fecha y, el mismo día, la última creada primero; el id desempata para que el cursor sea estable. */
	public static final Sort ORDER = Sort.by(Sort.Order.desc("issueDate"), Sort.Order.desc("createdAt"),
			Sort.Order.desc("id"));

	private final InvoiceRepository invoices;

	private final InvoiceSeriesRepository series;

	private final InvoicePaymentRepository payments;

	private final InvoiceEventRepository events;

	private final InvoiceNumbering numbering;

	private final DocumentPdf pdf;

	private final Customers customers;

	private final TaxTypeService taxTypes;

	private final LinePricing pricing;

	private final PaymentMethodService paymentMethods;

	private final CompanySettingsService settings;

	private final FileStorage files;

	private final ApplicationEventPublisher publisher;

	private final Clock clock;

	InvoiceService(InvoiceRepository invoices, InvoiceSeriesRepository series, InvoicePaymentRepository payments,
			InvoiceEventRepository events, InvoiceNumbering numbering, DocumentPdf pdf, Customers customers,
			TaxTypeService taxTypes, LinePricing pricing, PaymentMethodService paymentMethods, CompanySettingsService settings,
			FileStorage files, ApplicationEventPublisher publisher, Clock clock) {
		this.invoices = invoices;
		this.series = series;
		this.payments = payments;
		this.events = events;
		this.numbering = numbering;
		this.pdf = pdf;
		this.customers = customers;
		this.taxTypes = taxTypes;
		this.pricing = pricing;
		this.paymentMethods = paymentMethods;
		this.settings = settings;
		this.files = files;
		this.publisher = publisher;
		this.clock = clock;
	}

	// --- Consultas ---

	@Transactional(readOnly = true)
	public List<InvoiceSeries> series() {
		return series.findAllOrdered();
	}

	@Transactional(readOnly = true)
	public Window<Invoice> list(Status status, String query, int limit, ScrollPosition position) {
		Specification<Invoice> spec = status.matching();
		if (query != null && !query.isBlank()) {
			String text = "%" + query.strip().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%")
				.replace("_", "\\_") + "%";
			spec = spec.and((root, criteria, cb) -> cb.or(cb.like(cb.lower(root.get("fullNumber")), text, '\\'),
					cb.like(cb.lower(root.get("customerName")), text, '\\')));
		}
		Window<Invoice> window = invoices.findBy(spec, q -> q.sortBy(ORDER).limit(limit).scroll(position));
		// Los vencimientos se cargan aquí: el listado calcula fuera de la transacción si están vencidas.
		window.forEach(Invoice::dues);
		return window;
	}

	@Transactional(readOnly = true)
	public InvoiceView get(UUID id) {
		return view(find(id));
	}

	/**
	 * Cifras del inicio (paso 1.21), solo de emitidas y en la zona horaria de la empresa: lo facturado este mes, lo
	 * pendiente, lo vencido y lo facturado en cada uno de los últimos seis meses.
	 */
	@Transactional(readOnly = true)
	public Figures figures() {
		LocalDate today = today();
		YearMonth current = YearMonth.from(today);
		YearMonth first = current.minusMonths(5);
		var monthly = new LinkedHashMap<YearMonth, Money>();
		for (int i = 0; i < 6; i++) {
			monthly.put(first.plusMonths(i), Money.zero(Money.EUR));
		}
		int thisMonth = 0;
		for (Invoice invoice : invoices.findIssuedSince(first.atDay(1))) {
			YearMonth month = YearMonth.from(invoice.issueDate());
			if (monthly.containsKey(month)) {
				monthly.merge(month, invoice.total(), Money::plus);
				if (month.equals(current)) {
					thisMonth++;
				}
			}
		}
		Money outstanding = Money.zero(Money.EUR);
		Money overdue = Money.zero(Money.EUR);
		int overdueCount = 0;
		for (Invoice invoice : invoices.findIssuedWithOutstanding()) {
			outstanding = outstanding.plus(invoice.outstanding());
			if (invoice.isOverdue(today)) {
				overdue = overdue.plus(invoice.outstanding());
				overdueCount++;
			}
		}
		return new Figures(current, monthly.get(current), thisMonth, outstanding, overdue, overdueCount,
				List.copyOf(monthly.entrySet()));
	}

	/** Nombre del cliente de cada factura de una página: el congelado al emitir o el actual de un borrador. */
	@Transactional(readOnly = true)
	public String customerName(Invoice invoice) {
		return invoice.customer()
			.map(Customer::name)
			.or(() -> customers.find(invoice.customerId()).map(Customers.Customer::name))
			.orElse("");
	}

	// --- Borradores ---

	@Transactional
	public InvoiceView create(DraftInput input) {
		Draft draft = validate(input);
		Instant now = clock.instant();
		Invoice invoice = invoices.saveAndFlush(Invoice.draft(TenantContext.requireTenantId(), draft, now));
		record(invoice, InvoiceEvent.Kind.CREATED, now, null);
		return view(invoice);
	}

	@Transactional
	public InvoiceView update(UUID id, DraftInput input, long expectedVersion) {
		Invoice invoice = find(id);
		requireDraft(invoice);
		Draft draft = validate(input);
		StaleVersionException.check(expectedVersion, invoice.version());
		Instant now = clock.instant();
		invoice.revise(draft, now);
		invoice = invoices.saveAndFlush(invoice);
		record(invoice, InvoiceEvent.Kind.UPDATED, now, null);
		return view(invoice);
	}

	/** Solo un borrador se puede borrar; una emitida se corrige con una rectificativa. */
	@Transactional
	public void delete(UUID id) {
		Invoice invoice = find(id);
		requireDraft(invoice);
		invoices.delete(invoice);
	}

	// --- Emisión ---

	/**
	 * Emite un borrador (pasos 1.14 y 1.16): recalcula con los porcentajes vigentes en su fecha, congela líneas, desglose
	 * y vencimientos, asigna el número, encadena la huella, guarda el PDF y publica {@link InvoiceIssued}.
	 */
	@Transactional
	public InvoiceView issue(UUID id, long expectedVersion) {
		Invoice invoice = find(id);
		requireDraft(invoice);
		StaleVersionException.check(expectedVersion, invoice.version());
		var check = new Violations();
		if (invoice.lines().isEmpty()) {
			check.add("lines", "invoice.lines.empty", "Una factura necesita al menos una línea.");
		}
		Optional<Customers.Customer> found = customers.find(invoice.customerId());
		if (found.isEmpty() || !found.get().isCustomer()) {
			check.add("customerId", "invoice.customer.invalid", "El cliente no existe o no está marcado como cliente.");
		}
		check.throwIfAny();
		Customers.Customer customer = found.orElseThrow();

		// 1. Recalcular con los porcentajes de su fecha (pueden haber cambiado desde que se guardó el borrador).
		Priced priced = pricing.price(invoice.lines(), invoice.issueDate(), invoice.equivalenceSurcharge(),
				invoice.withholdingTaxTypeId().orElse(null));
		PaymentMethodView method = paymentMethodFor(invoice, customer);
		List<Due> dues = method.terms().schedule(invoice.issueDate(), priced.totals().total());
		invoice.freeze(priced.lines(), priced.totals(), dues);
		invoices.flush();

		// 2. Número y huella, con sus filas bloqueadas hasta el final de la transacción.
		InvoiceSeries invoiceSeries = series.findById(invoice.seriesId()).orElseThrow();
		int year = settings.current().fiscalYearOf(invoice.issueDate());
		int number = numbering.next(invoiceSeries.id(), year);
		String fullNumber = invoiceSeries.format(year, number);
		Optional<String> previous = numbering.lockLastHash();
		String hash = hash(fullNumber, invoice.issueDate(), customer.taxId(), priced.totals().total(), previous);
		numbering.advance(hash);

		Instant now = clock.instant();
		var snapshot = new Customer(customer.name(), customer.taxId(), customer.addressLine1(), customer.addressLine2(),
				customer.postalCode(), customer.city(), customer.province(), customer.country(), customer.email());
		invoice.markIssued(new Issue(year, number, fullNumber, snapshot, method.method().id(), method.method().name(),
				hash, previous.orElse(null), now));
		invoice = invoices.saveAndFlush(invoice);

		// 3. PDF guardado: el que se envía y se descarga es siempre el mismo.
		// Las rutas van en minúsculas (paso 1.7); el nombre de descarga conserva el número tal cual.
		FilePath path = FilePath.of("invoices", String.valueOf(year), fullNumber.toLowerCase(Locale.ROOT) + ".pdf");
		files.put(path, pdf.render(document(invoice)), "application/pdf");
		invoice.attachPdf(path.value());
		invoice = invoices.saveAndFlush(invoice);

		record(invoice, InvoiceEvent.Kind.ISSUED, now, fullNumber);
		publisher.publishEvent(new InvoiceIssued(invoice.tenantId(), invoice.id(), fullNumber, invoice.issueDate(),
				invoice.customerId(), invoice.total().amount()));
		return view(invoice);
	}

	// --- Cobros (paso 1.17) ---

	@Transactional
	public InvoiceView collect(UUID id, PaymentInput input) {
		Invoice invoice = find(id);
		requireIssued(invoice);
		var check = new Violations();
		if (input.paidOn() == null) {
			check.add("paidOn", "required", "Este campo es obligatorio.");
		}
		else if (input.paidOn().isBefore(invoice.issueDate())) {
			check.add("paidOn", "payment.before_issue", "No puede ser anterior a la fecha de la factura.");
		}
		Money amount = null;
		if (input.amount() == null || input.amount().signum() <= 0 || input.amount().stripTrailingZeros().scale() > 2) {
			check.add("amount", "payment.amount.invalid", "Tiene que ser un importe mayor que cero, en céntimos.");
		}
		else {
			amount = Money.of(input.amount(), Money.EUR);
			if (amount.isGreaterThan(invoice.outstanding())) {
				check.add("amount", "payment.amount.exceeds", "No puede pasar de lo que queda por cobrar.");
			}
		}
		if (input.paymentMethodId() != null && !paymentMethods.exists(input.paymentMethodId())) {
			check.add("paymentMethodId", "payment_method.not_found", "No existe esa forma de pago.");
		}
		String note = check.optional("note", input.note(), 200);
		check.throwIfAny();

		Instant now = clock.instant();
		invoice.collect(amount, now);
		invoice = invoices.saveAndFlush(invoice);
		payments.saveAndFlush(new InvoicePayment(invoice.tenantId(), invoice.id(), input.paidOn(), amount,
				input.paymentMethodId(), note, now));
		record(invoice, InvoiceEvent.Kind.PAYMENT, now, amount.toPlainString());
		return view(invoice);
	}

	@Transactional
	public InvoiceView removePayment(UUID id, UUID paymentId) {
		Invoice invoice = find(id);
		InvoicePayment payment = payments.findByIdAndInvoiceId(paymentId, id)
			.orElseThrow(() -> new NotFoundException("payment.not_found", "No existe el cobro"));
		Instant now = clock.instant();
		invoice.uncollect(payment.amount(), now);
		invoice = invoices.saveAndFlush(invoice);
		payments.delete(payment);
		record(invoice, InvoiceEvent.Kind.PAYMENT_REMOVED, now, payment.amount().toPlainString());
		return view(invoice);
	}

	// --- Apoyo ---

	/** Lo que pinta el PDF de una factura emitida, con los datos del emisor de los ajustes. */
	private DocumentPdf.Document document(Invoice invoice) {
		Customer customer = invoice.customer().orElseThrow();
		return new DocumentPdf.Document("FACTURA", invoice.fullNumber().orElseThrow(),
				List.of("Fecha: " + DocumentPdf.date(invoice.issueDate())), DocumentPdf.Party.of(settings.current().details()),
				"CLIENTE",
				DocumentPdf.Party.of(customer.name(), customer.taxId(), customer.addressLine1(), customer.addressLine2(),
						customer.postalCode(), customer.city(), customer.province(), customer.email()),
				invoice.lines(), true, invoice.storedTaxes(), invoice.base(), invoice.total(),
				invoice.paymentMethodName(), invoice.dues(), invoice.notes(),
				Optional.of("Huella: " + invoice.hash().orElseThrow()));
	}

	Invoice find(UUID id) {
		return invoices.findById(id)
			.orElseThrow(() -> new NotFoundException("invoice.not_found", "No existe la factura"));
	}

	private InvoiceView view(Invoice invoice) {
		// La vista se usa fuera de la transacción: sus colecciones se cargan ahora.
		invoice.lines();
		invoice.dues();
		invoice.storedTaxes();
		List<DocumentCalculator.TaxLine> taxes = invoice.status() == Invoice.Status.ISSUED ? invoice.storedTaxes()
				: pricing
					.totals(invoice.lines(), invoice.issueDate(), invoice.equivalenceSurcharge(),
							invoice.withholdingTaxTypeId().orElse(null))
					.taxes();
		Optional<Customers.Customer> live = invoice.customer().isPresent() ? Optional.empty()
				: customers.find(invoice.customerId());
		InvoiceSeries invoiceSeries = series.findById(invoice.seriesId()).orElseThrow();
		return new InvoiceView(invoice, invoiceSeries, taxes, live,
				payments.findByInvoiceIdOrderByPaidOnAscIdAsc(invoice.id()), events.findByInvoice(invoice.id()));
	}

	/** Valida un borrador y calcula sus líneas y totales con los porcentajes vigentes en su fecha. */
	private Draft validate(DraftInput input) {
		var check = new Violations();
		UUID seriesId = input.seriesId();
		if (seriesId == null) {
			seriesId = series.findDefault().map(InvoiceSeries::id).orElse(null);
		}
		if (seriesId == null || series.findById(seriesId).filter(s -> !s.isRectifying()).isEmpty()) {
			check.add("seriesId", "invoice.series.invalid", "La serie no existe o es de rectificativas.");
		}
		if (input.issueDate() == null) {
			check.add("issueDate", "required", "Este campo es obligatorio.");
		}
		if (input.customerId() == null) {
			check.add("customerId", "required", "Este campo es obligatorio.");
		}
		else if (customers.find(input.customerId()).filter(Customers.Customer::isCustomer).isEmpty()) {
			check.add("customerId", "invoice.customer.invalid", "El cliente no existe o no está marcado como cliente.");
		}
		if (input.paymentMethodId() != null && !paymentMethods.exists(input.paymentMethodId())) {
			check.add("paymentMethodId", "payment_method.not_found", "No existe esa forma de pago.");
		}
		if (input.withholdingTaxTypeId() != null
				&& !taxTypes.exists(input.withholdingTaxTypeId(), TaxType.Kind.WITHHOLDING)) {
			check.add("withholdingTaxTypeId", "invoice.withholding.invalid",
					"Tiene que ser un tipo de retención de este tenant.");
		}
		String notes = check.optional("notes", input.notes(), 1000);
		List<LineData> valid = pricing.validate(check, input.lines(), input.issueDate());
		if (input.issueDate() != null && input.withholdingTaxTypeId() != null
				&& taxTypes.exists(input.withholdingTaxTypeId(), TaxType.Kind.WITHHOLDING)
				&& taxTypes.rateOn(input.withholdingTaxTypeId(), input.issueDate()).isEmpty()) {
			check.add("withholdingTaxTypeId", "invoice.tax_rate.missing",
					"Ese tipo no tiene porcentaje vigente en la fecha de la factura.");
		}
		check.throwIfAny();
		Priced priced = pricing.price(valid, input.issueDate(), input.equivalenceSurcharge(), input.withholdingTaxTypeId());
		return new Draft(seriesId, input.issueDate(), input.customerId(), input.paymentMethodId(),
				input.withholdingTaxTypeId(), input.equivalenceSurcharge(), notes, priced.lines(), priced.totals());
	}

	/** La forma de pago de la factura, si no la de la empresa, si no la por defecto del tenant. */
	private PaymentMethodView paymentMethodFor(Invoice invoice, Customers.Customer customer) {
		Optional<UUID> chosen = invoice.paymentMethodId().or(customer::paymentMethodId);
		if (chosen.isPresent()) {
			return paymentMethods.get(chosen.get());
		}
		return paymentMethods.list()
			.stream()
			.filter(view -> view.method().isDefault())
			.findFirst()
			.orElseThrow(() -> ValidationException.of("paymentMethodId", "invoice.payment_method.missing",
					"No hay forma de pago: elige una o marca una por defecto en Ajustes."));
	}

	/** Huella encadenada (ADR 0010). */
	static String hash(String number, LocalDate date, String customerTaxId, Money total, Optional<String> previous) {
		String record = String.join("|", number, date.toString(), customerTaxId, total.rounded().amount()
			.setScale(2)
			.toPlainString(), previous.orElse(""));
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(record.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is always available", ex);
		}
	}

	void record(Invoice invoice, InvoiceEvent.Kind kind, Instant at, String detail) {
		Optional<CurrentUser> user = TenantContext.currentUser();
		events.saveAndFlush(new InvoiceEvent(invoice.tenantId(), invoice.id(), kind, at,
				user.map(CurrentUser::id).orElse(null), user.map(CurrentUser::name).orElse(null), detail));
	}

	private static void requireDraft(Invoice invoice) {
		if (invoice.status() != Invoice.Status.DRAFT) {
			throw new ConflictException("invoice.not_draft", "La factura ya está emitida y no se puede cambiar");
		}
	}

	static void requireIssued(Invoice invoice) {
		if (invoice.status() != Invoice.Status.ISSUED) {
			throw new ConflictException("invoice.not_issued", "La factura todavía es un borrador");
		}
	}

	/** Hoy en la zona horaria de la empresa (ajustes, paso 1.9): decide si una factura está vencida. */
	@Transactional(readOnly = true)
	public LocalDate today() {
		return LocalDate.now(clock.withZone(zone()));
	}

	ZoneId zone() {
		return ZoneId.of(settings.current().details().timeZone());
	}

	/** Qué facturas lista: todas (por defecto), borradores o emitidas. */
	public enum Status {

		ALL("all"), DRAFT("draft"), ISSUED("issued");

		private final String parameter;

		Status(String parameter) {
			this.parameter = parameter;
		}

		public static Optional<Status> fromParameter(String parameter) {
			for (Status status : values()) {
				if (status.parameter.equals(parameter)) {
					return Optional.of(status);
				}
			}
			return Optional.empty();
		}

		Specification<Invoice> matching() {
			return switch (this) {
				case ALL -> Specification.unrestricted();
				case DRAFT -> (root, criteria, cb) -> cb.equal(root.get("status"), "draft");
				case ISSUED -> (root, criteria, cb) -> cb.equal(root.get("status"), "issued");
			};
		}

	}

	/** Un borrador tal como llega, sin validar. Sin serie, la por defecto. */
	public record DraftInput(UUID seriesId, LocalDate issueDate, UUID customerId, UUID paymentMethodId,
			UUID withholdingTaxTypeId, boolean equivalenceSurcharge, String notes, List<LineInput> lines) {
	}

	/** Cifras de facturación del inicio; {@code monthly} va del mes más antiguo al actual. */
	public record Figures(YearMonth month, Money invoicedThisMonth, int invoicesThisMonth, Money outstanding,
			Money overdue, int overdueCount, List<Map.Entry<YearMonth, Money>> monthly) {
	}

	/** Un cobro tal como llega; {@code amount} en euros. */
	public record PaymentInput(LocalDate paidOn, BigDecimal amount, UUID paymentMethodId, String note) {
	}

	/**
	 * Factura con lo que se muestra de ella: desglose (guardado o, en un borrador, calculado), el cliente actual si aún
	 * es borrador, sus cobros y sus eventos.
	 */
	public record InvoiceView(Invoice invoice, InvoiceSeries series, List<DocumentCalculator.TaxLine> taxes,
			Optional<Customers.Customer> liveCustomer, List<InvoicePayment> payments, List<InvoiceEvent> events) {
	}

}
