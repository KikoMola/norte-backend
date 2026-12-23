package com.norte.purchasing.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.norte.catalog.Products;
import com.norte.parties.Customers;
import com.norte.parties.Customers.Customer;
import com.norte.purchasing.GoodsReceiptVoided;
import com.norte.purchasing.GoodsReceived;
import com.norte.purchasing.PendingReceipts;
import com.norte.purchasing.application.PurchaseDocuments.Valid;
import com.norte.purchasing.domain.GoodsReceipt;
import com.norte.purchasing.domain.GoodsReceiptRepository;
import com.norte.purchasing.domain.PurchaseOrder;
import com.norte.purchasing.domain.PurchaseOrder.Details;
import com.norte.purchasing.domain.PurchaseOrder.Item;
import com.norte.purchasing.domain.PurchaseOrder.Status;
import com.norte.purchasing.domain.PurchaseOrderLine;
import com.norte.purchasing.domain.PurchaseOrderRepository;
import com.norte.purchasing.domain.PurchaseOrderRepository.Pending;
import com.norte.purchasing.domain.SupplierInvoice;
import com.norte.purchasing.domain.SupplierInvoiceRepository;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.documents.DocumentDelivery;
import com.norte.shared.application.documents.DocumentDelivery.Link;
import com.norte.shared.application.documents.DocumentLists;
import com.norte.shared.application.documents.DocumentNumbering;
import com.norte.shared.application.documents.DocumentPdf;
import com.norte.shared.application.documents.DocumentPdf.Party;
import com.norte.shared.application.documents.LineQuantity;
import com.norte.shared.application.pricing.LinePricing;
import com.norte.shared.application.pricing.LinePricing.LineInput;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import com.norte.shared.domain.pricing.Fulfilment;
import com.norte.shared.domain.pricing.LineData;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Pedidos de compra y sus recepciones (paso 4.1). */
@Service
public class PurchaseOrderService implements PendingReceipts {

	private final PurchaseOrderRepository orders;

	private final GoodsReceiptRepository receipts;

	private final SupplierInvoiceRepository invoices;

	private final PurchaseDocuments documents;

	private final LinePricing pricing;

	private final Products products;

	private final Customers parties;

	private final DocumentNumbering numbering;

	private final DocumentDelivery delivery;

	private final CompanySettingsService settings;

	private final ApplicationEventPublisher publisher;

	private final Clock clock;

	PurchaseOrderService(PurchaseOrderRepository orders, GoodsReceiptRepository receipts,
			SupplierInvoiceRepository invoices, PurchaseDocuments documents, LinePricing pricing, Products products,
			Customers parties, DocumentNumbering numbering, DocumentDelivery delivery, CompanySettingsService settings,
			ApplicationEventPublisher publisher, Clock clock) {
		this.orders = orders;
		this.receipts = receipts;
		this.invoices = invoices;
		this.documents = documents;
		this.pricing = pricing;
		this.products = products;
		this.parties = parties;
		this.numbering = numbering;
		this.delivery = delivery;
		this.settings = settings;
		this.publisher = publisher;
		this.clock = clock;
	}

	// --- Consultas ---

	@Transactional(readOnly = true)
	public Window<PurchaseOrder> list(Filter filter, String query, UUID supplierId, int limit,
			ScrollPosition position) {
		Specification<PurchaseOrder> spec = filter.matching()
			.and(DocumentLists.containing(query, "number", "partyName"))
			.and(DocumentLists.with("partyId", supplierId));
		return orders.findBy(spec, q -> q.sortBy(DocumentLists.ORDER).limit(limit).scroll(position));
	}

	@Transactional(readOnly = true)
	public PurchaseOrderView get(UUID id) {
		return view(orders.findById(id).orElseThrow(PurchaseOrderService::notFound));
	}

	@Transactional(readOnly = true)
	public Link pdf(UUID id) {
		return delivery.link(pdf(orders.findById(id).orElseThrow(PurchaseOrderService::notFound)));
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, BigDecimal> byProduct() {
		return orders.pendingByProduct().stream().collect(Collectors.toMap(Pending::getProductId, Pending::getQuantity));
	}

	// --- Alta y cambios ---

	@Transactional
	public PurchaseOrderView create(PurchaseOrderInput input) {
		Details details = validate(input);
		String number = numbering.next(DocumentNumbering.Prefix.PC, details.header().issueDate());
		return view(orders
			.saveAndFlush(PurchaseOrder.create(TenantContext.requireTenantId(), number, details, clock.instant())));
	}

	@Transactional
	public PurchaseOrderView update(UUID id, PurchaseOrderInput input, long expectedVersion) {
		PurchaseOrder order = lockUntouched(id);
		StaleVersionException.check(expectedVersion, order.version());
		order.update(validate(input), clock.instant());
		return view(orders.saveAndFlush(order));
	}

	@Transactional
	public void delete(UUID id) {
		PurchaseOrder order = lock(id);
		if (order.status() != Status.DRAFT) {
			throw new ConflictException("purchase_order.not_draft", "Solo se puede borrar un pedido sin enviar");
		}
		if (!invoices.findByPurchaseOrderIdOrderByCreatedAtAsc(id).isEmpty()) {
			throw new ConflictException("purchase_order.in_progress", "Hay facturas de proveedor de este pedido");
		}
		orders.delete(order);
	}

	/** Lo envía por correo o, sin él, solo lo marca como enviado. */
	@Transactional
	public PurchaseOrderView send(UUID id, boolean byEmail, String to, String message) {
		PurchaseOrder order = lock(id);
		requireLive(order);
		String address = byEmail ? delivery.send("purchase_order", pdf(order), order.issueDate(),
				order.expectedDate().orElse(null), to, message) : null;
		order.send(address, clock.instant());
		return view(orders.saveAndFlush(order));
	}

	@Transactional
	public PurchaseOrderView cancel(UUID id, long expectedVersion) {
		PurchaseOrder order = lockUntouched(id);
		StaleVersionException.check(expectedVersion, order.version());
		order.cancel(clock.instant());
		return view(orders.saveAndFlush(order));
	}

	// --- Recepciones ---

	/** Registra lo que ha llegado y publica {@link GoodsReceived}. */
	@Transactional
	public GoodsReceipt receive(UUID id, ReceiptInput input) {
		PurchaseOrder order = lock(id);
		requireLive(order);
		if (order.status() == Status.DRAFT) {
			throw new ConflictException("purchase_order.not_sent", "Marca el pedido como enviado antes de recibirlo");
		}
		var check = new Violations();
		if (input.receivedOn() == null) {
			check.add("receivedOn", "required", "Este campo es obligatorio.");
		}
		else if (input.receivedOn().isBefore(order.issueDate())) {
			check.add("receivedOn", "delivery.before_order", "No puede ser anterior a la fecha del pedido.");
		}
		String reference = check.optional("supplierReference", input.supplierReference(), 60);
		String text = check.optional("notes", input.notes(), 1000);
		Map<UUID, BigDecimal> pending = order.lines()
			.stream()
			.collect(Collectors.toMap(PurchaseOrderLine::id, PurchaseOrderLine::pending));
		Map<UUID, BigDecimal> quantities = LineQuantity.validate(check, input.lines(), pending);
		check.throwIfAny();

		Instant now = clock.instant();
		order.receive(quantities, now);
		orders.saveAndFlush(order);
		GoodsReceipt receipt = receipts.saveAndFlush(GoodsReceipt.register(order,
				numbering.next(DocumentNumbering.Prefix.RC, input.receivedOn()), input.receivedOn(), reference, text,
				quantities, now));
		publisher.publishEvent(new GoodsReceived(receipt.tenantId(), receipt.id(), receipt.number(),
				receipt.issueDate(),
				receipt.lines()
					.stream()
					.filter(line -> line.productId().isPresent())
					.map(line -> new GoodsReceived.Line(line.productId().get(), line.quantity()))
					.toList()));
		return receipt;
	}

	@Transactional(readOnly = true)
	public Window<GoodsReceipt> receipts(String query, int limit, ScrollPosition position) {
		return receipts.findBy(
				DocumentLists.<GoodsReceipt>containing(query, "number", "partyName", "supplierReference"),
				q -> q.sortBy(DocumentLists.ORDER).limit(limit).scroll(position));
	}

	@Transactional(readOnly = true)
	public GoodsReceipt receipt(UUID id) {
		GoodsReceipt receipt = findReceipt(id);
		receipt.lines();
		return receipt;
	}

	/** Número del pedido de cada recepción. */
	@Transactional(readOnly = true)
	public Map<UUID, String> orderNumbers(Collection<GoodsReceipt> list) {
		return orders.findAllById(list.stream().map(GoodsReceipt::orderId).collect(Collectors.toSet()))
			.stream()
			.collect(Collectors.toMap(PurchaseOrder::id, PurchaseOrder::number));
	}

	@Transactional
	public GoodsReceipt voidReceipt(UUID id) {
		GoodsReceipt receipt = findReceipt(id);
		PurchaseOrder order = lock(receipt.orderId());
		if (receipt.isVoided()) {
			throw new ConflictException("goods_receipt.voided", "La recepción ya está anulada");
		}
		order.unreceive(receipt.quantities(), clock.instant());
		orders.saveAndFlush(order);
		receipt.voidIt();
		GoodsReceipt saved = receipts.saveAndFlush(receipt);
		publisher.publishEvent(new GoodsReceiptVoided(saved.tenantId(), saved.id(), saved.number()));
		return saved;
	}

	// --- Apoyo ---

	private GoodsReceipt findReceipt(UUID id) {
		return receipts.findById(id)
			.orElseThrow(() -> new NotFoundException("goods_receipt.not_found", "No existe la recepción"));
	}

	private PurchaseOrder lock(UUID id) {
		return orders.findForUpdate(id).orElseThrow(PurchaseOrderService::notFound);
	}

	private static NotFoundException notFound() {
		return new NotFoundException("purchase_order.not_found", "No existe el pedido de compra");
	}

	private PurchaseOrder lockUntouched(UUID id) {
		PurchaseOrder order = lock(id);
		requireLive(order);
		if (order.isInProgress()) {
			throw new ConflictException("purchase_order.in_progress", "Ya se ha recibido parte del pedido");
		}
		return order;
	}

	private static void requireLive(PurchaseOrder order) {
		if (order.status() == Status.CANCELLED) {
			throw new ConflictException("purchase_order.cancelled", "El pedido está cancelado");
		}
	}

	private Totals totals(PurchaseOrder order) {
		return pricing.totals(order.lines().stream().map(PurchaseOrderLine::data).toList(), order.issueDate(), false, null);
	}

	private PurchaseOrderView view(PurchaseOrder order) {
		return new PurchaseOrderView(order, totals(order), receipts.findByOrderIdOrderByCreatedAtDesc(order.id()),
				invoices.findByPurchaseOrderIdOrderByCreatedAtAsc(order.id())
					.stream()
					.filter(invoice -> invoice.status() != SupplierInvoice.Status.VOIDED)
					.toList());
	}

	private DocumentPdf.Document pdf(PurchaseOrder order) {
		Customer supplier = parties.find(order.partyId()).orElseThrow();
		Totals totals = totals(order);
		var facts = new ArrayList<String>();
		facts.add("Fecha: " + DocumentPdf.date(order.issueDate()));
		order.expectedDate().ifPresent(date -> facts.add("Entrega: " + DocumentPdf.date(date)));
		return new DocumentPdf.Document("PEDIDO DE COMPRA", order.number(), facts,
				Party.of(settings.current().details()), "PROVEEDOR",
				Party.of(supplier.name(), supplier.taxId(), supplier.addressLine1(), supplier.addressLine2(),
						supplier.postalCode(), supplier.city(), supplier.province(), supplier.email()),
				order.lines().stream().map(PurchaseOrderLine::data).toList(), true, totals.taxes(), totals.base(),
				totals.total(), Optional.empty(), List.of(), order.notes(), Optional.empty());
	}

	private Details validate(PurchaseOrderInput input) {
		var check = new Violations();
		if (input.expectedDate() != null && input.orderDate() != null
				&& input.expectedDate().isBefore(input.orderDate())) {
			check.add("expectedDate", "delivery.before_order", "No puede ser anterior a la fecha del pedido.");
		}
		Optional<Valid> valid = documents.validate(check, "orderDate", input.supplierId(), input.orderDate(), null,
				input.notes(), input.lines());
		check.throwIfAny();
		Valid document = valid.orElseThrow();
		List<LineData> lines = document.priced().lines();
		Map<UUID, Products.Item> known = products
			.find(lines.stream().map(LineData::productId).filter(Objects::nonNull).collect(Collectors.toSet()));
		return new Details(document.header(), input.expectedDate(), lines.stream()
			.map(line -> new Item(line, line.productId() != null && known.containsKey(line.productId())
					&& known.get(line.productId()).stocked()))
			.toList(), document.priced().totals());
	}

	/** Qué pedidos lista. */
	public enum Filter {

		OPEN, DRAFT, TO_RECEIVE, COMPLETED, CANCELLED, ALL;

		public static Optional<Filter> fromParameter(String parameter) {
			return Stream.of(values()).filter(value -> value.name().toLowerCase(Locale.ROOT).equals(parameter)).findFirst();
		}

		Specification<PurchaseOrder> matching() {
			Specification<PurchaseOrder> sent = DocumentLists.with("state", "sent");
			Specification<PurchaseOrder> pending = (root, criteria, cb) -> root.get("receiptStatus")
				.in(Fulfilment.PENDING.code(), Fulfilment.PARTIAL.code());
			Specification<PurchaseOrder> draft = DocumentLists.with("state", "draft");
			return switch (this) {
				case OPEN -> draft.or(sent.and(pending));
				case DRAFT -> draft;
				case TO_RECEIVE -> sent.and(pending);
				case COMPLETED -> sent.and(Specification.not(pending));
				case CANCELLED -> DocumentLists.with("state", "cancelled");
				case ALL -> Specification.unrestricted();
			};
		}

	}

	/** Un pedido tal como llega, sin validar. */
	public record PurchaseOrderInput(UUID supplierId, LocalDate orderDate, LocalDate expectedDate, String notes,
			List<LineInput> lines) {
	}

	public record ReceiptInput(LocalDate receivedOn, String supplierReference, String notes, List<LineQuantity> lines) {
	}

	public record PurchaseOrderView(PurchaseOrder order, Totals totals, List<GoodsReceipt> receipts,
			List<SupplierInvoice> invoices) {
	}

}
