package com.norte.sales.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.norte.catalog.Products;
import com.norte.invoicing.InvoiceDraftDeleted;
import com.norte.invoicing.InvoiceDrafts;
import com.norte.invoicing.InvoiceDrafts.NewDraft;
import com.norte.parties.Customers;
import com.norte.parties.Customers.Customer;
import com.norte.sales.DeliveryNoteIssued;
import com.norte.sales.DeliveryNoteVoided;
import com.norte.sales.PendingDeliveries;
import com.norte.sales.application.SalesDocuments.Valid;
import com.norte.sales.domain.DeliveryNote;
import com.norte.sales.domain.DeliveryNoteRepository;
import com.norte.sales.domain.InvoicedLine;
import com.norte.sales.domain.InvoicedLineRepository;
import com.norte.sales.domain.Quote;
import com.norte.sales.domain.QuoteRepository;
import com.norte.sales.domain.SalesOrder;
import com.norte.sales.domain.SalesOrder.Details;
import com.norte.sales.domain.SalesOrder.Item;
import com.norte.sales.domain.SalesOrderLine;
import com.norte.sales.domain.SalesOrderRepository;
import com.norte.sales.domain.SalesOrderRepository.Pending;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.documents.DocumentLists;
import com.norte.shared.application.documents.DocumentNumbering;
import com.norte.shared.application.documents.LineQuantity;
import com.norte.shared.application.pricing.LinePricing.LineInput;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;
import com.norte.shared.domain.pricing.CommercialDocument.Header;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import com.norte.shared.domain.pricing.Fulfilment;
import com.norte.shared.domain.pricing.LineData;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Pedidos de venta (pasos 3.4 a 3.6): alta, entrega con albarán y factura de lo que toque. */
@Service
public class SalesOrderService implements PendingDeliveries {

	private final SalesOrderRepository orders;

	private final QuoteRepository quotes;

	private final DeliveryNoteRepository notes;

	private final InvoicedLineRepository invoiced;

	private final SalesDocuments documents;

	private final Products products;

	private final Customers customers;

	private final InvoiceDrafts invoices;

	private final DocumentNumbering numbering;

	private final CompanySettingsService settings;

	private final ApplicationEventPublisher publisher;

	private final Clock clock;

	SalesOrderService(SalesOrderRepository orders, QuoteRepository quotes, DeliveryNoteRepository notes,
			InvoicedLineRepository invoiced, SalesDocuments documents, Products products, Customers customers,
			InvoiceDrafts invoices, DocumentNumbering numbering, CompanySettingsService settings,
			ApplicationEventPublisher publisher, Clock clock) {
		this.orders = orders;
		this.quotes = quotes;
		this.notes = notes;
		this.invoiced = invoiced;
		this.documents = documents;
		this.products = products;
		this.customers = customers;
		this.invoices = invoices;
		this.numbering = numbering;
		this.settings = settings;
		this.publisher = publisher;
		this.clock = clock;
	}

	// --- Consultas ---

	@Transactional(readOnly = true)
	public Window<SalesOrder> list(Filter filter, String query, UUID customerId, int limit, ScrollPosition position) {
		Specification<SalesOrder> spec = filter.matching()
			.and(DocumentLists.containing(query, "number", "partyName", "customerReference"))
			.and(DocumentLists.with("partyId", customerId));
		return orders.findBy(spec, q -> q.sortBy(DocumentLists.ORDER).limit(limit).scroll(position));
	}

	@Transactional(readOnly = true)
	public SalesOrderView get(UUID id) {
		return view(find(id));
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, BigDecimal> byProduct() {
		return orders.pendingByProduct().stream().collect(Collectors.toMap(Pending::getProductId, Pending::getQuantity));
	}

	// --- Alta y cambios ---

	@Transactional
	public SalesOrderView create(SalesOrderInput input) {
		Details details = validate(input);
		return view(save(null, details));
	}

	/** El pedido de un presupuesto aceptado, con sus líneas tal cual y fecha de hoy. */
	void createFrom(Quote quote) {
		var header = new Header(quote.partyId(), quote.partyName(), settings.today(), quote.equivalenceSurcharge(),
				quote.notes().orElse(null));
		save(quote.id(), new Details(header, null, null, items(quote.lines()), documents.totals(quote, quote.lines())));
	}

	private SalesOrder save(UUID quoteId, Details details) {
		String number = numbering.next(DocumentNumbering.Prefix.PV, details.header().issueDate());
		return orders.saveAndFlush(
				SalesOrder.create(TenantContext.requireTenantId(), number, quoteId, details, clock.instant()));
	}

	@Transactional
	public SalesOrderView update(UUID id, SalesOrderInput input, long expectedVersion) {
		SalesOrder order = findUntouched(id, expectedVersion);
		order.update(validate(input), clock.instant());
		return view(orders.saveAndFlush(order));
	}

	@Transactional
	public SalesOrderView cancel(UUID id, long expectedVersion) {
		SalesOrder order = findUntouched(id, expectedVersion);
		order.cancel(clock.instant());
		return view(orders.saveAndFlush(order));
	}

	// --- Entrega (paso 3.5) ---

	/** Crea el albarán y publica {@link DeliveryNoteIssued}. */
	@Transactional
	public DeliveryNote deliver(UUID id, DeliveryInput input) {
		SalesOrder order = lock(id);
		requireConfirmed(order);
		var check = new Violations();
		if (input.deliveredOn() == null) {
			check.add("deliveredOn", "required", "Este campo es obligatorio.");
		}
		else if (input.deliveredOn().isBefore(order.issueDate())) {
			check.add("deliveredOn", "delivery.before_order", "No puede ser anterior a la fecha del pedido.");
		}
		String text = check.optional("notes", input.notes(), 1000);
		Map<UUID, BigDecimal> pending = order.lines()
			.stream()
			.collect(Collectors.toMap(SalesOrderLine::id, SalesOrderLine::pendingDelivery));
		Map<UUID, BigDecimal> quantities = LineQuantity.validate(check, input.lines(), pending);
		check.throwIfAny();

		Instant now = clock.instant();
		order.deliver(quantities, now);
		orders.saveAndFlush(order);
		Customer customer = customers.find(order.partyId()).orElseThrow();
		DeliveryNote note = notes.saveAndFlush(DeliveryNote.issue(order,
				numbering.next(DocumentNumbering.Prefix.A, input.deliveredOn()), input.deliveredOn(),
				new DeliveryNote.Address(customer.addressLine1(), customer.addressLine2(), customer.postalCode(),
						customer.city(), customer.province(), customer.country()),
				text, quantities, now));
		publisher.publishEvent(new DeliveryNoteIssued(note.tenantId(), note.id(), note.number(), note.issueDate(),
				note.lines()
					.stream()
					.filter(line -> line.productId().isPresent())
					.map(line -> new DeliveryNoteIssued.Line(line.productId().get(), line.quantity()))
					.toList()));
		return note;
	}

	/** Anula un albarán: lo que salió vuelve a estar pendiente, salvo que ya se haya facturado. */
	@Transactional
	public DeliveryNote voidNote(DeliveryNote note) {
		SalesOrder order = lock(note.orderId());
		if (note.isVoided()) {
			throw new ConflictException("delivery_note.voided", "El albarán ya está anulado");
		}
		Map<UUID, BigDecimal> quantities = note.quantities();
		boolean alreadyInvoiced = order.lines()
			.stream()
			.filter(line -> quantities.containsKey(line.id()))
			.anyMatch(line -> line.delivered().subtract(quantities.get(line.id())).compareTo(line.invoiced()) < 0);
		if (alreadyInvoiced) {
			throw new ConflictException("delivery_note.invoiced", "Lo que lleva este albarán ya está facturado");
		}
		order.undeliver(quantities, clock.instant());
		orders.saveAndFlush(order);
		note.voidIt();
		DeliveryNote saved = notes.saveAndFlush(note);
		publisher.publishEvent(new DeliveryNoteVoided(saved.tenantId(), saved.id(), saved.number()));
		return saved;
	}

	// --- Factura (paso 3.6) ---

	/** Crea un borrador de factura con todo lo que se puede facturar ya. */
	@Transactional
	public UUID invoice(UUID id) {
		SalesOrder order = lock(id);
		requireConfirmed(order);
		Map<UUID, BigDecimal> quantities = order.invoiceableQuantities();
		if (quantities.isEmpty()) {
			throw new ConflictException("sales_order.nothing_to_invoice",
					"No hay nada que facturar: entrega antes los productos");
		}
		List<LineInput> lines = order.lines().stream().filter(line -> quantities.containsKey(line.id())).map(line -> {
			LineData data = line.data();
			return new LineInput(data.productId(), data.description(), quantities.get(line.id()), data.unit(),
					data.unitPrice().amount(), data.discount().value(), data.taxTypeId());
		}).toList();
		String notes = order.customerReference()
			.map(reference -> "Pedido " + order.number() + " · Su referencia: " + reference)
			.orElse("Pedido " + order.number());
		UUID invoiceId = invoices
			.create(new NewDraft(order.partyId(), order.equivalenceSurcharge(), notes, lines));
		order.invoice(quantities, clock.instant());
		orders.saveAndFlush(order);
		invoiced.saveAll(quantities.entrySet()
			.stream()
			.map(entry -> new InvoicedLine(order.tenantId(), order.id(), entry.getKey(), invoiceId, entry.getValue()))
			.toList());
		return invoiceId;
	}

	/** Si se borra el borrador, lo que facturaba vuelve a estar pendiente. Va en la misma transacción que el borrado. */
	@EventListener
	@Transactional
	public void on(InvoiceDraftDeleted event) {
		List<InvoicedLine> lines = invoiced.findByInvoiceId(event.invoiceId());
		if (lines.isEmpty()) {
			return;
		}
		SalesOrder order = lock(lines.getFirst().orderId());
		order.uninvoice(lines.stream().collect(Collectors.toMap(InvoicedLine::orderLineId, InvoicedLine::quantity)),
				clock.instant());
		orders.saveAndFlush(order);
		invoiced.deleteAll(lines);
	}

	// --- Apoyo ---

	private SalesOrder find(UUID id) {
		return orders.findById(id).orElseThrow(SalesOrderService::notFound);
	}

	private SalesOrder lock(UUID id) {
		return orders.findForUpdate(id).orElseThrow(SalesOrderService::notFound);
	}

	private static NotFoundException notFound() {
		return new NotFoundException("sales_order.not_found", "No existe el pedido");
	}

	private SalesOrder findUntouched(UUID id, long expectedVersion) {
		SalesOrder order = lock(id);
		requireConfirmed(order);
		if (order.isInProgress()) {
			throw new ConflictException("sales_order.in_progress", "Ya se ha entregado o facturado parte del pedido");
		}
		StaleVersionException.check(expectedVersion, order.version());
		return order;
	}

	private static void requireConfirmed(SalesOrder order) {
		if (order.status() == SalesOrder.Status.CANCELLED) {
			throw new ConflictException("sales_order.cancelled", "El pedido está cancelado");
		}
	}

	private SalesOrderView view(SalesOrder order) {
		List<UUID> invoiceIds = invoiced.findByOrderId(order.id()).stream().map(InvoicedLine::invoiceId).distinct().toList();
		return new SalesOrderView(order,
				documents.totals(order, order.lines().stream().map(SalesOrderLine::data).toList()),
				order.quoteId().flatMap(quotes::findById).orElse(null),
				notes.findByOrderIdOrderByCreatedAtDesc(order.id()),
				invoiceIds.isEmpty() ? Map.of() : invoices.numbers(invoiceIds));
	}

	private Details validate(SalesOrderInput input) {
		var check = new Violations();
		String reference = check.optional("customerReference", input.customerReference(), 60);
		if (input.expectedDate() != null && input.orderDate() != null
				&& input.expectedDate().isBefore(input.orderDate())) {
			check.add("expectedDate", "delivery.before_order", "No puede ser anterior a la fecha del pedido.");
		}
		Optional<Valid> valid = documents.validate(check, "orderDate", input.customerId(), input.orderDate(),
				input.equivalenceSurcharge(), input.notes(), input.lines());
		check.throwIfAny();
		Valid document = valid.orElseThrow();
		return new Details(document.header(), input.expectedDate(), reference, items(document.priced().lines()),
				document.priced().totals());
	}

	/** Solo se entregan los productos físicos del catálogo; un servicio o una línea libre se facturan sin más. */
	private List<Item> items(List<LineData> lines) {
		var ids = lines.stream().map(LineData::productId).filter(Objects::nonNull).collect(Collectors.toSet());
		Map<UUID, Products.Item> known = products.find(ids);
		return lines.stream()
			.map(line -> new Item(line, line.productId() != null && known.containsKey(line.productId())
					&& known.get(line.productId()).stocked()))
			.toList();
	}

	/** Qué pedidos lista. */
	public enum Filter {

		OPEN, TO_DELIVER, TO_INVOICE, COMPLETED, CANCELLED, ALL;

		public static Optional<Filter> fromParameter(String parameter) {
			return Stream.of(values()).filter(value -> value.name().toLowerCase(Locale.ROOT).equals(parameter)).findFirst();
		}

		Specification<SalesOrder> matching() {
			Specification<SalesOrder> live = DocumentLists.with("cancelled", false);
			Specification<SalesOrder> toDeliver = (root, criteria, cb) -> root.get("deliveryStatus")
				.in(Fulfilment.PENDING.code(), Fulfilment.PARTIAL.code());
			Specification<SalesOrder> notInvoiced = (root, criteria, cb) -> cb.notEqual(root.get("invoicingStatus"),
					Fulfilment.DONE.code());
			return switch (this) {
				case OPEN -> live.and(toDeliver.or(notInvoiced));
				case TO_DELIVER -> live.and(toDeliver);
				case TO_INVOICE -> live.and(DocumentLists.with("invoiceable", true));
				case COMPLETED -> live.and(Specification.not(toDeliver.or(notInvoiced)));
				case CANCELLED -> DocumentLists.with("cancelled", true);
				case ALL -> Specification.unrestricted();
			};
		}

	}

	/** Un pedido tal como llega, sin validar. */
	public record SalesOrderInput(UUID customerId, LocalDate orderDate, LocalDate expectedDate,
			String customerReference, boolean equivalenceSurcharge, String notes, List<LineInput> lines) {
	}

	public record DeliveryInput(LocalDate deliveredOn, String notes, List<LineQuantity> lines) {
	}

	/** @param quote de dónde sale, o {@code null} */
	public record SalesOrderView(SalesOrder order, Totals totals, Quote quote, List<DeliveryNote> deliveryNotes,
			Map<UUID, Optional<String>> invoices) {
	}

}
