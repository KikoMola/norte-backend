package com.norte.sales.api;

import java.net.URI;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.norte.contract.api.SalesOrdersApi;
import com.norte.contract.model.DeliveryInputDto;
import com.norte.contract.model.DeliveryNoteDto;
import com.norte.contract.model.PartyRefDto;
import com.norte.contract.model.ProductUnitDto;
import com.norte.contract.model.SalesOrderDto;
import com.norte.contract.model.SalesOrderInputDto;
import com.norte.contract.model.SalesOrderInvoiceRefDto;
import com.norte.contract.model.SalesOrderLineDto;
import com.norte.contract.model.SalesOrderPageDto;
import com.norte.contract.model.SalesOrderStatusDto;
import com.norte.contract.model.SalesOrderSummaryDto;
import com.norte.sales.application.DeliveryNoteService;
import com.norte.sales.application.SalesOrderService;
import com.norte.sales.application.SalesOrderService.DeliveryInput;
import com.norte.sales.application.SalesOrderService.Filter;
import com.norte.sales.application.SalesOrderService.SalesOrderInput;
import com.norte.sales.application.SalesOrderService.SalesOrderView;
import com.norte.sales.domain.DeliveryNote;
import com.norte.sales.domain.SalesOrder;
import com.norte.sales.domain.SalesOrderLine;
import com.norte.shared.api.DateCursor;
import com.norte.shared.api.Documents;
import com.norte.shared.api.ETags;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.application.documents.LineQuantity;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.pricing.LineData;

import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Pedidos de venta (pasos 3.4 a 3.6). */
@RestController
class SalesOrdersController implements SalesOrdersApi {

	private static final DateCursor CURSOR = new DateCursor("issueDate");

	private final SalesOrderService orders;

	private final DeliveryNoteService notes;

	SalesOrdersController(SalesOrderService orders, DeliveryNoteService notes) {
		this.orders = orders;
		this.notes = notes;
	}

	@Override
	@RequiresPermission(Permission.SALES_ORDER_READ)
	public ResponseEntity<SalesOrderPageDto> listSalesOrders(String cursor, Integer limit, String q, String status,
			UUID customerId) {
		Filter filter = Filter.fromParameter(status == null ? "open" : status)
			.orElseThrow(() -> new InvalidParameterException("Filtro no admitido: " + status));
		Window<SalesOrder> window = orders.list(filter, q, customerId, limit == null ? 25 : limit,
				CURSOR.decode(cursor));
		return ResponseEntity.ok(new SalesOrderPageDto(
				window.stream().map(SalesOrdersController::summary).toList(), CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.SALES_ORDER_EDIT)
	public ResponseEntity<SalesOrderDto> createSalesOrder(SalesOrderInputDto body, UUID idempotencyKey) {
		SalesOrderView view = orders.create(toInput(body));
		return ResponseEntity.created(URI.create("/api/v1/sales-orders/" + view.order().id()))
			.eTag(ETags.of(view.order().version()))
			.body(toDto(view));
	}

	@Override
	@RequiresPermission(Permission.SALES_ORDER_READ)
	public ResponseEntity<SalesOrderDto> getSalesOrder(UUID salesOrderId) {
		return respond(orders.get(salesOrderId));
	}

	@Override
	@RequiresPermission(Permission.SALES_ORDER_EDIT)
	public ResponseEntity<SalesOrderDto> updateSalesOrder(String ifMatch, UUID salesOrderId, SalesOrderInputDto body) {
		return respond(orders.update(salesOrderId, toInput(body), ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.SALES_ORDER_EDIT)
	public ResponseEntity<SalesOrderDto> cancelSalesOrder(String ifMatch, UUID salesOrderId) {
		return respond(orders.cancel(salesOrderId, ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.SALES_ORDER_EDIT)
	public ResponseEntity<DeliveryNoteDto> deliverSalesOrder(UUID salesOrderId, DeliveryInputDto body,
			UUID idempotencyKey) {
		DeliveryNote note = orders.deliver(salesOrderId, new DeliveryInput(body.getDeliveredOn(), body.getNotes(), body
			.getLines()
			.stream()
			.map(line -> new LineQuantity(line.getOrderLineId(), Documents.quantity(line.getQuantity())))
			.toList()));
		return ResponseEntity.created(URI.create("/api/v1/delivery-notes/" + note.id()))
			.body(DeliveryNotesController.toDto(note, notes.orderNumbers(List.of(note))));
	}

	@Override
	@RequiresPermission({ Permission.SALES_ORDER_EDIT, Permission.INVOICE_EDIT })
	public ResponseEntity<SalesOrderInvoiceRefDto> invoiceSalesOrder(UUID salesOrderId, UUID idempotencyKey) {
		UUID invoiceId = orders.invoice(salesOrderId);
		return ResponseEntity.created(URI.create("/api/v1/invoices/" + invoiceId))
			.body(new SalesOrderInvoiceRefDto(invoiceId));
	}

	private static ResponseEntity<SalesOrderDto> respond(SalesOrderView view) {
		return ResponseEntity.ok().eTag(ETags.of(view.order().version())).body(toDto(view));
	}

	private static SalesOrderInput toInput(SalesOrderInputDto body) {
		return new SalesOrderInput(body.getCustomerId(), body.getOrderDate(), body.getExpectedDate(),
				body.getCustomerReference(), Boolean.TRUE.equals(body.getEquivalenceSurcharge()), body.getNotes(),
				Documents.lineInputs(body.getLines()));
	}

	private static SalesOrderSummaryDto summary(SalesOrder order) {
		var dto = new SalesOrderSummaryDto(order.id(), order.number(),
				SalesOrderStatusDto.fromValue(order.status().code()), Documents.fulfilment(order.deliveryStatus()),
				Documents.fulfilment(order.invoicingStatus()), order.isInvoiceable(),
				new PartyRefDto(order.partyId(), order.partyName()), order.issueDate(), Documents.money(order.total()));
		dto.setExpectedDate(order.expectedDate().orElse(null));
		return dto;
	}

	private static SalesOrderLineDto toDto(SalesOrderLine line) {
		LineData data = line.data();
		var dto = new SalesOrderLineDto(data.description(), Documents.quantity(data.quantity()),
				ProductUnitDto.fromValue(data.unit()), Documents.price(data.unitPrice()), data.taxTypeId(),
				data.vatRate().toPlainString(), data.surchargeRate().toPlainString(), Documents.money(data.base()),
				line.id(), line.needsDelivery(), Documents.quantity(line.delivered()),
				Documents.quantity(line.invoiced()));
		dto.setProductId(data.productId());
		dto.setDiscount(data.discount().isZero() ? null : data.discount().toPlainString());
		return dto;
	}

	private static SalesOrderDto toDto(SalesOrderView view) {
		SalesOrder order = view.order();
		Map<UUID, String> number = Map.of(order.id(), order.number());
		var dto = new SalesOrderDto(order.id(), order.number(), SalesOrderStatusDto.fromValue(order.status().code()),
				Documents.fulfilment(order.deliveryStatus()), Documents.fulfilment(order.invoicingStatus()),
				order.isInvoiceable(), new PartyRefDto(order.partyId(), order.partyName()), order.issueDate(),
				order.equivalenceSurcharge(), order.lines().stream().map(SalesOrdersController::toDto).toList(),
				view.totals().taxes().stream().map(Documents::tax).toList(), Documents.totals(view.totals()),
				view.deliveryNotes().stream().map(note -> DeliveryNotesController.summary(note, number)).toList(),
				view.invoices()
					.entrySet()
					.stream()
					.map(entry -> Documents.ref(entry.getKey(), entry.getValue().orElse(null)))
					.toList(),
				order.createdAt().atOffset(ZoneOffset.UTC), order.updatedAt().atOffset(ZoneOffset.UTC));
		dto.setExpectedDate(order.expectedDate().orElse(null));
		dto.setCustomerReference(order.customerReference().orElse(null));
		dto.setQuote(view.quote() == null ? null : Documents.ref(view.quote().id(), view.quote().number()));
		dto.setNotes(order.notes().orElse(null));
		return dto;
	}

}
