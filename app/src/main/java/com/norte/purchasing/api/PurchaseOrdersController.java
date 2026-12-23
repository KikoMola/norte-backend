package com.norte.purchasing.api;

import java.net.URI;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.norte.contract.api.GoodsReceiptsApi;
import com.norte.contract.api.PurchaseOrdersApi;
import com.norte.contract.model.DeliveryNoteLineDto;
import com.norte.contract.model.DownloadLinkDto;
import com.norte.contract.model.GoodsReceiptDto;
import com.norte.contract.model.GoodsReceiptInputDto;
import com.norte.contract.model.GoodsReceiptPageDto;
import com.norte.contract.model.GoodsReceiptStatusDto;
import com.norte.contract.model.GoodsReceiptSummaryDto;
import com.norte.contract.model.PartyRefDto;
import com.norte.contract.model.ProductUnitDto;
import com.norte.contract.model.PurchaseOrderDto;
import com.norte.contract.model.PurchaseOrderInputDto;
import com.norte.contract.model.PurchaseOrderLineDto;
import com.norte.contract.model.PurchaseOrderPageDto;
import com.norte.contract.model.PurchaseOrderSendInputDto;
import com.norte.contract.model.PurchaseOrderStatusDto;
import com.norte.contract.model.PurchaseOrderSummaryDto;
import com.norte.purchasing.application.PurchaseOrderService;
import com.norte.purchasing.application.PurchaseOrderService.Filter;
import com.norte.purchasing.application.PurchaseOrderService.PurchaseOrderInput;
import com.norte.purchasing.application.PurchaseOrderService.PurchaseOrderView;
import com.norte.purchasing.application.PurchaseOrderService.ReceiptInput;
import com.norte.purchasing.domain.GoodsReceipt;
import com.norte.purchasing.domain.PurchaseOrder;
import com.norte.purchasing.domain.PurchaseOrderLine;
import com.norte.shared.api.DateCursor;
import com.norte.shared.api.Documents;
import com.norte.shared.api.ETags;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.application.documents.DocumentDelivery.Link;
import com.norte.shared.application.documents.LineQuantity;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.pricing.LineData;

import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Pedidos de compra y recepciones (paso 4.1). */
@RestController
class PurchaseOrdersController implements PurchaseOrdersApi, GoodsReceiptsApi {

	private static final DateCursor CURSOR = new DateCursor("issueDate");

	private final PurchaseOrderService orders;

	PurchaseOrdersController(PurchaseOrderService orders) {
		this.orders = orders;
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_READ)
	public ResponseEntity<PurchaseOrderPageDto> listPurchaseOrders(String cursor, Integer limit, String q,
			String status, UUID supplierId) {
		Filter filter = Filter.fromParameter(status == null ? "open" : status)
			.orElseThrow(() -> new InvalidParameterException("Filtro no admitido: " + status));
		Window<PurchaseOrder> window = orders.list(filter, q, supplierId, limit == null ? 25 : limit,
				CURSOR.decode(cursor));
		return ResponseEntity.ok(new PurchaseOrderPageDto(window.stream().map(order -> {
			var dto = new PurchaseOrderSummaryDto(order.id(), order.number(), status(order),
					Documents.fulfilment(order.receiptStatus()), new PartyRefDto(order.partyId(), order.partyName()),
					order.issueDate(), Documents.money(order.total()));
			dto.setExpectedDate(order.expectedDate().orElse(null));
			return dto;
		}).toList(), CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_EDIT)
	public ResponseEntity<PurchaseOrderDto> createPurchaseOrder(PurchaseOrderInputDto body, UUID idempotencyKey) {
		PurchaseOrderView view = orders.create(toInput(body));
		return ResponseEntity.created(URI.create("/api/v1/purchase-orders/" + view.order().id()))
			.eTag(ETags.of(view.order().version()))
			.body(toDto(view));
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_READ)
	public ResponseEntity<PurchaseOrderDto> getPurchaseOrder(UUID purchaseOrderId) {
		return respond(orders.get(purchaseOrderId));
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_EDIT)
	public ResponseEntity<PurchaseOrderDto> updatePurchaseOrder(String ifMatch, UUID purchaseOrderId,
			PurchaseOrderInputDto body) {
		return respond(orders.update(purchaseOrderId, toInput(body), ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_EDIT)
	public ResponseEntity<Void> deletePurchaseOrder(UUID purchaseOrderId) {
		orders.delete(purchaseOrderId);
		return ResponseEntity.noContent().build();
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_READ)
	public ResponseEntity<DownloadLinkDto> getPurchaseOrderPdf(UUID purchaseOrderId) {
		Link link = orders.pdf(purchaseOrderId);
		return ResponseEntity.ok(new DownloadLinkDto(link.url(), link.expiresAt().atOffset(ZoneOffset.UTC)));
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_EDIT)
	public ResponseEntity<PurchaseOrderDto> sendPurchaseOrder(UUID purchaseOrderId, PurchaseOrderSendInputDto body,
			UUID idempotencyKey) {
		return respond(orders.send(purchaseOrderId, !Boolean.FALSE.equals(body.getByEmail()), body.getTo(),
				body.getMessage()));
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_EDIT)
	public ResponseEntity<PurchaseOrderDto> cancelPurchaseOrder(String ifMatch, UUID purchaseOrderId) {
		return respond(orders.cancel(purchaseOrderId, ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_EDIT)
	public ResponseEntity<GoodsReceiptDto> receivePurchaseOrder(UUID purchaseOrderId, GoodsReceiptInputDto body,
			UUID idempotencyKey) {
		GoodsReceipt receipt = orders.receive(purchaseOrderId, new ReceiptInput(body.getReceivedOn(),
				body.getSupplierReference(), body.getNotes(),
				body.getLines()
					.stream()
					.map(line -> new LineQuantity(line.getOrderLineId(), Documents.quantity(line.getQuantity())))
					.toList()));
		return ResponseEntity.created(URI.create("/api/v1/goods-receipts/" + receipt.id())).body(toDto(receipt));
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_READ)
	public ResponseEntity<GoodsReceiptPageDto> listGoodsReceipts(String cursor, Integer limit, String q) {
		Window<GoodsReceipt> window = orders.receipts(q, limit == null ? 25 : limit, CURSOR.decode(cursor));
		Map<UUID, String> numbers = orders.orderNumbers(window.getContent());
		return ResponseEntity.ok(new GoodsReceiptPageDto(
				window.stream().map(receipt -> summary(receipt, numbers.get(receipt.orderId()))).toList(),
				CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_READ)
	public ResponseEntity<GoodsReceiptDto> getGoodsReceipt(UUID goodsReceiptId) {
		return ResponseEntity.ok(toDto(orders.receipt(goodsReceiptId)));
	}

	@Override
	@RequiresPermission(Permission.PURCHASE_ORDER_EDIT)
	public ResponseEntity<GoodsReceiptDto> voidGoodsReceipt(UUID goodsReceiptId) {
		return ResponseEntity.ok(toDto(orders.voidReceipt(goodsReceiptId)));
	}

	private static ResponseEntity<PurchaseOrderDto> respond(PurchaseOrderView view) {
		return ResponseEntity.ok().eTag(ETags.of(view.order().version())).body(toDto(view));
	}

	private static PurchaseOrderInput toInput(PurchaseOrderInputDto body) {
		return new PurchaseOrderInput(body.getSupplierId(), body.getOrderDate(), body.getExpectedDate(),
				body.getNotes(), Documents.lineInputs(body.getLines()));
	}

	private static PurchaseOrderStatusDto status(PurchaseOrder order) {
		return PurchaseOrderStatusDto.fromValue(order.status().code());
	}

	private static GoodsReceiptStatusDto status(GoodsReceipt receipt) {
		return receipt.isVoided() ? GoodsReceiptStatusDto.VOIDED : GoodsReceiptStatusDto.RECEIVED;
	}

	private static GoodsReceiptSummaryDto summary(GoodsReceipt receipt, String orderNumber) {
		return new GoodsReceiptSummaryDto(receipt.id(), receipt.number(), status(receipt),
				new PartyRefDto(receipt.partyId(), receipt.partyName()), Documents.ref(receipt.orderId(), orderNumber),
				receipt.issueDate());
	}

	private GoodsReceiptDto toDto(GoodsReceipt receipt) {
		var dto = new GoodsReceiptDto(receipt.id(), receipt.number(), status(receipt),
				new PartyRefDto(receipt.partyId(), receipt.partyName()),
				Documents.ref(receipt.orderId(), orders.orderNumbers(List.of(receipt)).get(receipt.orderId())),
				receipt.issueDate(), receipt.lines().stream().map(line -> {
					var item = new DeliveryNoteLineDto(line.description(), Documents.quantity(line.quantity()),
							ProductUnitDto.fromValue(line.unit()));
					item.setProductId(line.productId().orElse(null));
					return item;
				}).toList(), receipt.createdAt().atOffset(ZoneOffset.UTC));
		dto.setSupplierReference(receipt.supplierReference().orElse(null));
		dto.setNotes(receipt.notes().orElse(null));
		return dto;
	}

	private static PurchaseOrderLineDto toDto(PurchaseOrderLine line) {
		LineData data = line.data();
		var dto = new PurchaseOrderLineDto(data.description(), Documents.quantity(data.quantity()),
				ProductUnitDto.fromValue(data.unit()), Documents.price(data.unitPrice()), data.taxTypeId(),
				data.vatRate().toPlainString(), data.surchargeRate().toPlainString(), Documents.money(data.base()),
				line.id(), line.needsReceipt(), Documents.quantity(line.received()));
		dto.setProductId(data.productId());
		dto.setDiscount(data.discount().isZero() ? null : data.discount().toPlainString());
		return dto;
	}

	private static PurchaseOrderDto toDto(PurchaseOrderView view) {
		PurchaseOrder order = view.order();
		var dto = new PurchaseOrderDto(order.id(), order.number(), status(order),
				Documents.fulfilment(order.receiptStatus()), new PartyRefDto(order.partyId(), order.partyName()),
				order.issueDate(), order.lines().stream().map(PurchaseOrdersController::toDto).toList(),
				view.totals().taxes().stream().map(Documents::tax).toList(), Documents.totals(view.totals()),
				view.receipts().stream().map(receipt -> summary(receipt, order.number())).toList(),
				view.invoices().stream().map(invoice -> Documents.ref(invoice.id(), invoice.supplierNumber())).toList(),
				order.createdAt().atOffset(ZoneOffset.UTC), order.updatedAt().atOffset(ZoneOffset.UTC));
		dto.setExpectedDate(order.expectedDate().orElse(null));
		dto.setNotes(order.notes().orElse(null));
		dto.setSentAt(order.sentAt().map(at -> at.atOffset(ZoneOffset.UTC)).orElse(null));
		dto.setSentTo(order.sentTo().orElse(null));
		return dto;
	}

}
