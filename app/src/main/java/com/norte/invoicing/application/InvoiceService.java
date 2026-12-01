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
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.norte.invoicing.InvoiceIssued;
import com.norte.invoicing.domain.Invoice;
import com.norte.invoicing.domain.Invoice.Customer;
import com.norte.invoicing.domain.Invoice.Draft;
import com.norte.invoicing.domain.Invoice.Issue;
import com.norte.invoicing.domain.InvoiceCalculator;
import com.norte.invoicing.domain.InvoiceCalculator.Totals;
import com.norte.invoicing.domain.InvoiceEvent;
import com.norte.invoicing.domain.InvoiceEventRepository;
import com.norte.invoicing.domain.InvoiceLine.LineData;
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
import com.norte.shared.application.files.FilePath;
import com.norte.shared.application.files.FileStorage;
import com.norte.shared.application.payment.PaymentMethodService;
import com.norte.shared.application.payment.PaymentMethodService.PaymentMethodView;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.tax.TaxTypeService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;
import com.norte.shared.domain.error.ValidationException;
import com.norte.shared.domain.payment.PaymentTerms;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import com.norte.shared.domain.settings.CompanySettings;
import com.norte.shared.domain.tax.TaxRatePeriod.Rate;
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

	/** Unidades de las líneas: las mismas que las del catálogo (paso 1.11). */
	public static final Set<String> UNITS = Set.of("unit", "hour", "day", "month", "kg", "km", "m", "m2", "l");

	/** Por fecha y, el mismo día, la última creada primero; el id desempata para que el cursor sea estable. */
	public static final Sort ORDER = Sort.by(Sort.Order.desc("issueDate"), Sort.Order.desc("createdAt"),
			Sort.Order.desc("id"));

	private final InvoiceRepository invoices;

	private final InvoiceSeriesRepository series;

	private final InvoicePaymentRepository payments;

	private final InvoiceEventRepository events;

	private final InvoiceNumbering numbering;

	private final InvoicePdf pdf;

	private final Customers customers;

	private final TaxTypeService taxTypes;

	private final PaymentMethodService paymentMethods;

	private final CompanySettingsService settings;

	private final FileStorage files;

	private final ApplicationEventPublisher publisher;

	private final Clock clock;

	InvoiceService(InvoiceRepository invoices, InvoiceSeriesRepository series, InvoicePaymentRepository payments,
			InvoiceEventRepository events, InvoiceNumbering numbering, InvoicePdf pdf, Customers customers,
			TaxTypeService taxTypes, PaymentMethodService paymentMethods, CompanySettingsService settings,
			FileStorage files, ApplicationEventPublisher publisher, Clock clock) {
		this.invoices = invoices;
		this.series = series;
		this.payments = payments;
		this.events = events;
		this.numbering = numbering;
		this.pdf = pdf;
		this.customers = customers;
		this.taxTypes = taxTypes;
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
		Priced priced = price(invoice.lines(), invoice.issueDate(), invoice.equivalenceSurcharge(),
				invoice.withholdingTaxTypeId().orElse(null));
		PaymentMethodView method = paymentMethodFor(invoice, customer);
		List<Due> dues = method.terms().schedule(invoice.issueDate(), priced.totals().total());
		invoice.freeze(priced.lines(), priced.totals(), dues);
		invoices.flush();

		// 2. Número y huella, con sus filas bloqueadas hasta el final de la transacción.
		InvoiceSeries invoiceSeries = series.findById(invoice.seriesId()).orElseThrow();
		int year = fiscalYear(invoice.issueDate());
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
	InvoicePdf.Document document(Invoice invoice) {
		CompanySettings.Details seller = settings.current().details();
		Customer customer = invoice.customer().orElseThrow();
		return new InvoicePdf.Document(invoice.fullNumber().orElseThrow(), invoice.issueDate(),
				new InvoicePdf.Party(seller.legalName(), seller.taxId(), addressLines(seller.addressLine1(),
						seller.addressLine2(), seller.postalCode(), seller.city(), seller.province()),
						Optional.ofNullable(seller.email())),
				new InvoicePdf.Party(customer.name(), customer.taxId(), addressLines(customer.addressLine1(),
						customer.addressLine2(), customer.postalCode(), customer.city(), customer.province()),
						Optional.ofNullable(customer.email())),
				invoice.lines(), UNIT_LABELS, invoice.storedTaxes(), invoice.base(), invoice.total(),
				invoice.paymentMethodName(), invoice.dues(), invoice.notes(), invoice.hash().orElseThrow());
	}

	private static final java.util.Map<String, String> UNIT_LABELS = java.util.Map.of("unit", "ud.", "hour", "h",
			"day", "día", "month", "mes", "kg", "kg", "km", "km", "m", "m", "m2", "m²", "l", "l");

	private static List<String> addressLines(String line1, String line2, String postalCode, String city,
			String province) {
		var lines = new ArrayList<String>();
		Optional.ofNullable(line1).ifPresent(lines::add);
		Optional.ofNullable(line2).ifPresent(lines::add);
		String place = String.join(" ", java.util.stream.Stream.of(postalCode, city)
			.filter(java.util.Objects::nonNull)
			.toList());
		String region = String.join(", ", java.util.stream.Stream.of(place.isBlank() ? null : place, province)
			.filter(java.util.Objects::nonNull)
			.toList());
		if (!region.isBlank()) {
			lines.add(region);
		}
		return lines;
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
		List<InvoiceCalculator.TaxLine> taxes = invoice.status() == Invoice.Status.ISSUED ? invoice.storedTaxes()
				: InvoiceCalculator.calculate(calculatorLines(invoice.lines()), invoice.equivalenceSurcharge(),
						withholdingRate(invoice.withholdingTaxTypeId().orElse(null), invoice.issueDate()))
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
		List<LineInput> lines = input.lines() == null ? List.of() : input.lines();
		if (lines.size() > Invoice.MAX_LINES) {
			check.add("lines", "invoice.lines.size", "Una factura admite hasta " + Invoice.MAX_LINES + " líneas.");
		}
		var valid = new ArrayList<LineData>();
		for (int i = 0; i < lines.size(); i++) {
			validLine(check, "lines[" + i + "].", lines.get(i), input.issueDate()).ifPresent(valid::add);
		}
		if (input.issueDate() != null && input.withholdingTaxTypeId() != null
				&& taxTypes.exists(input.withholdingTaxTypeId(), TaxType.Kind.WITHHOLDING)
				&& taxTypes.rateOn(input.withholdingTaxTypeId(), input.issueDate()).isEmpty()) {
			check.add("withholdingTaxTypeId", "invoice.tax_rate.missing",
					"Ese tipo no tiene porcentaje vigente en la fecha de la factura.");
		}
		check.throwIfAny();
		Priced priced = price(valid, input.issueDate(), input.equivalenceSurcharge(), input.withholdingTaxTypeId());
		return new Draft(seriesId, input.issueDate(), input.customerId(), input.paymentMethodId(),
				input.withholdingTaxTypeId(), input.equivalenceSurcharge(), notes, priced.lines(), priced.totals());
	}

	private Optional<LineData> validLine(Violations check, String prefix, LineInput line, LocalDate issueDate) {
		String description = check.required(prefix + "description", line.description(), 1000);
		BigDecimal quantity = line.quantity();
		if (quantity == null || quantity.signum() == 0 || quantity.stripTrailingZeros().scale() > 4) {
			check.add(prefix + "quantity", "invoice.line.quantity.invalid",
					"La cantidad no puede ser cero y admite hasta 4 decimales.");
			quantity = null;
		}
		if (line.unit() == null || !UNITS.contains(line.unit())) {
			check.add(prefix + "unit", "product.unit.invalid", "La unidad no es una de las admitidas.");
		}
		BigDecimal price = line.unitPrice();
		if (price == null || price.signum() < 0 || price.stripTrailingZeros().scale() > 4) {
			check.add(prefix + "unitPrice", "amount.invalid", "El importe no es válido.");
			price = null;
		}
		Percentage discount = Percentage.ZERO;
		if (line.discount() != null) {
			try {
				discount = new Percentage(line.discount());
			}
			catch (IllegalArgumentException ex) {
				check.add(prefix + "discount", "rate.invalid", "Tiene que ser un porcentaje entre 0 y 100.");
			}
		}
		Optional<Rate> rate = Optional.empty();
		if (line.taxTypeId() == null || !taxTypes.exists(line.taxTypeId(), TaxType.Kind.VAT)) {
			check.add(prefix + "taxTypeId", "product.tax_type.invalid", "Tiene que ser un tipo de IVA de este tenant.");
		}
		else if (issueDate != null) {
			rate = taxTypes.rateOn(line.taxTypeId(), issueDate);
			if (rate.isEmpty()) {
				check.add(prefix + "taxTypeId", "invoice.tax_rate.missing",
						"Ese tipo no tiene porcentaje vigente en la fecha de la factura.");
			}
		}
		if (description == null || quantity == null || price == null || rate.isEmpty()) {
			return Optional.empty();
		}
		Money unitPrice = Money.of(price, Money.EUR);
		return Optional.of(new LineData(line.productId(), description, quantity, line.unit(), unitPrice, discount,
				line.taxTypeId(), Percentage.ZERO, Percentage.ZERO, Money.zero(Money.EUR)));
	}

	/** Pone a cada línea los porcentajes vigentes en {@code date} y calcula bases y totales (ADR 0010). */
	private Priced price(List<LineData> lines, LocalDate date, boolean equivalenceSurcharge, UUID withholdingTypeId) {
		var withRates = new ArrayList<LineData>();
		for (LineData line : lines) {
			Rate rate = taxTypes.rateOn(line.taxTypeId(), date)
				.orElseThrow(() -> ValidationException.of("lines", "invoice.tax_rate.missing",
						"Algún tipo de IVA no tiene porcentaje vigente en la fecha de la factura."));
			withRates.add(new LineData(line.productId(), line.description(), line.quantity(), line.unit(),
					line.unitPrice(), line.discount(), line.taxTypeId(), rate.rate(),
					rate.equivalenceSurcharge().orElse(Percentage.ZERO), Money.zero(Money.EUR)));
		}
		Totals totals = InvoiceCalculator.calculate(calculatorLines(withRates), equivalenceSurcharge,
				withholdingRate(withholdingTypeId, date));
		var priced = new ArrayList<LineData>();
		for (int i = 0; i < withRates.size(); i++) {
			LineData line = withRates.get(i);
			priced.add(new LineData(line.productId(), line.description(), line.quantity(), line.unit(),
					line.unitPrice(), line.discount(), line.taxTypeId(), line.vatRate(), line.surchargeRate(),
					totals.lineBases().get(i)));
		}
		return new Priced(List.copyOf(priced), totals);
	}

	private static List<InvoiceCalculator.Line> calculatorLines(List<LineData> lines) {
		return lines.stream()
			.map(line -> new InvoiceCalculator.Line(line.quantity(), line.unitPrice(), line.discount(), line.vatRate(),
					line.surchargeRate()))
			.toList();
	}

	private Optional<Percentage> withholdingRate(UUID withholdingTypeId, LocalDate date) {
		return withholdingTypeId == null ? Optional.empty()
				: taxTypes.rateOn(withholdingTypeId, date).map(Rate::rate);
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

	/**
	 * Ejercicio de una fecha según el mes de inicio de los ajustes (paso 1.9): con inicio en julio, el 3 de marzo de 2027
	 * es del ejercicio 2026.
	 */
	private int fiscalYear(LocalDate date) {
		int startMonth = settings.current().details().fiscalYearStartMonth();
		return date.getMonthValue() >= startMonth ? date.getYear() : date.getYear() - 1;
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

	private record Priced(List<LineData> lines, Totals totals) {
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

	/** Una línea tal como llega. {@code discount} es un porcentaje (0 a 100). */
	public record LineInput(UUID productId, String description, BigDecimal quantity, String unit, BigDecimal unitPrice,
			BigDecimal discount, UUID taxTypeId) {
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
	public record InvoiceView(Invoice invoice, InvoiceSeries series, List<InvoiceCalculator.TaxLine> taxes,
			Optional<Customers.Customer> liveCustomer, List<InvoicePayment> payments, List<InvoiceEvent> events) {
	}

}
