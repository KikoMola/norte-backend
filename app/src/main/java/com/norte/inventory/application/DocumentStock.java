package com.norte.inventory.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;

import com.norte.inventory.domain.StockMovement;
import com.norte.inventory.domain.StockMovement.Kind;
import com.norte.inventory.domain.StockMovementRepository;
import com.norte.inventory.domain.Warehouse;
import com.norte.inventory.domain.WarehouseRepository;
import com.norte.purchasing.GoodsReceiptVoided;
import com.norte.purchasing.GoodsReceived;
import com.norte.sales.DeliveryNoteIssued;
import com.norte.sales.DeliveryNoteVoided;
import com.norte.shared.application.TenantContext;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Mueve el almacén principal con las recepciones y los albaranes (paso 7.2). Repetir un evento no cambia nada. */
@Component
class DocumentStock {

	private final WarehouseRepository warehouses;

	private final StockMovementRepository movements;

	private final StockBalances balances;

	private final Clock clock;

	DocumentStock(WarehouseRepository warehouses, StockMovementRepository movements, StockBalances balances,
			Clock clock) {
		this.warehouses = warehouses;
		this.movements = movements;
		this.balances = balances;
		this.clock = clock;
	}

	@ApplicationModuleListener
	void on(GoodsReceived event) {
		var quantities = new TreeMap<UUID, BigDecimal>();
		event.lines().forEach(line -> quantities.merge(line.productId(), line.quantity(), BigDecimal::add));
		move(Kind.RECEIPT, event.goodsReceiptId(), event.number(), event.date(), quantities);
	}

	@ApplicationModuleListener
	void on(DeliveryNoteIssued event) {
		var quantities = new TreeMap<UUID, BigDecimal>();
		event.lines().forEach(line -> quantities.merge(line.productId(), line.quantity().negate(), BigDecimal::add));
		move(Kind.DELIVERY, event.deliveryNoteId(), event.number(), event.date(), quantities);
	}

	@ApplicationModuleListener
	void on(GoodsReceiptVoided event) {
		undo(event.goodsReceiptId());
	}

	@ApplicationModuleListener
	void on(DeliveryNoteVoided event) {
		undo(event.deliveryNoteId());
	}

	/** Se permite quedarse en negativo: la mercancía ya ha salido, falte lo que falte por apuntar. */
	private void move(Kind kind, UUID documentId, String number, LocalDate date, SortedMap<UUID, BigDecimal> quantities) {
		Optional<Warehouse> warehouse = warehouses.findByByDefaultTrue();
		if (warehouse.isEmpty() || !movements.findByDocumentId(documentId).isEmpty()) {
			return;
		}
		save(quantities.entrySet()
			.stream()
			.map(entry -> StockMovement.ofDocument(TenantContext.requireTenantId(), warehouse.get().id(), entry.getKey(),
					date, kind, entry.getValue(), documentId, number, clock.instant()))
			.toList());
	}

	private void undo(UUID documentId) {
		List<StockMovement> found = movements.findByDocumentId(documentId);
		if (found.stream().noneMatch(StockMovement::isVoided)) {
			save(found.stream()
				.sorted(Comparator.comparing(StockMovement::productId))
				.map(movement -> movement.undo(clock.instant()))
				.toList());
		}
	}

	/** Los saldos, siempre en orden de producto: así dos documentos a la vez no se bloquean entre sí. */
	private void save(List<StockMovement> list) {
		movements.saveAllAndFlush(list);
		list.forEach(movement -> balances.add(movement.warehouseId(), movement.productId(), movement.quantity()));
	}

}
