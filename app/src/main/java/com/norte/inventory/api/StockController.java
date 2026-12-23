package com.norte.inventory.api;

import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.norte.catalog.Products.Item;
import com.norte.contract.api.StockApi;
import com.norte.contract.model.ProductStockDto;
import com.norte.contract.model.ProductUnitDto;
import com.norte.contract.model.StockAdjustmentInputDto;
import com.norte.contract.model.StockItemDto;
import com.norte.contract.model.StockLineInputDto;
import com.norte.contract.model.StockListDto;
import com.norte.contract.model.StockMovementDto;
import com.norte.contract.model.StockMovementKindDto;
import com.norte.contract.model.StockMovementListDto;
import com.norte.contract.model.StockMovementPageDto;
import com.norte.contract.model.StockProductDto;
import com.norte.contract.model.StockTransferInputDto;
import com.norte.contract.model.WarehouseRefDto;
import com.norte.contract.model.WarehouseStockDto;
import com.norte.inventory.application.StockService;
import com.norte.inventory.application.StockService.MovementView;
import com.norte.inventory.application.StockService.ProductStock;
import com.norte.inventory.application.StockService.Stock;
import com.norte.inventory.application.StockService.StockLine;
import com.norte.inventory.application.StockService.StockPage;
import com.norte.inventory.domain.StockMovement;
import com.norte.inventory.domain.StockMovement.Kind;
import com.norte.inventory.domain.Warehouse;
import com.norte.shared.api.DateCursor;
import com.norte.shared.api.Documents;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.access.Permission;

import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Existencias, movimientos, recuentos y traspasos (pasos 7.1 y 7.3). */
@RestController
class StockController implements StockApi {

	private static final DateCursor CURSOR = new DateCursor("issueDate");

	private final StockService stock;

	StockController(StockService stock) {
		this.stock = stock;
	}

	@Override
	@RequiresPermission(Permission.INVENTORY_READ)
	public ResponseEntity<StockListDto> listStock(String q, String status, Integer limit) {
		boolean onlyShort = switch (status == null ? "all" : status) {
			case "all" -> false;
			case "short" -> true;
			default -> throw new InvalidParameterException("Filtro no admitido: " + status);
		};
		StockPage page = stock.list(q, onlyShort, limit == null ? 50 : limit);
		return ResponseEntity
			.ok(new StockListDto(page.items().stream().map(StockController::toDto).toList(), page.hasMore()));
	}

	@Override
	@RequiresPermission(Permission.INVENTORY_READ)
	public ResponseEntity<ProductStockDto> getProductStock(UUID productId) {
		ProductStock found = stock.product(productId);
		return ResponseEntity.ok(new ProductStockDto(toDto(found.stock()),
				found.byWarehouse()
					.entrySet()
					.stream()
					.map(entry -> new WarehouseStockDto(ref(entry.getKey()), Documents.quantity(entry.getValue())))
					.toList()));
	}

	@Override
	@RequiresPermission(Permission.INVENTORY_READ)
	public ResponseEntity<StockMovementPageDto> listStockMovements(String cursor, Integer limit, UUID productId,
			UUID warehouseId, String kind) {
		Kind only = kind == null || kind.equals("all") ? null
				: Kind.fromCode(kind).orElseThrow(() -> new InvalidParameterException("Clase no admitida: " + kind));
		Window<StockMovement> window = stock.movements(productId, warehouseId, only, limit == null ? 25 : limit,
				CURSOR.decode(cursor));
		return ResponseEntity.ok(new StockMovementPageDto(toDtos(stock.views(window.getContent())),
				CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.INVENTORY_EDIT)
	public ResponseEntity<StockMovementListDto> adjustStock(StockAdjustmentInputDto body, UUID idempotencyKey) {
		return ResponseEntity.ok(new StockMovementListDto(toDtos(
				stock.adjust(body.getWarehouseId(), body.getDate(), body.getNote(), lines(body.getLines())))));
	}

	@Override
	@RequiresPermission(Permission.INVENTORY_EDIT)
	public ResponseEntity<StockMovementListDto> transferStock(StockTransferInputDto body, UUID idempotencyKey) {
		return ResponseEntity.ok(new StockMovementListDto(toDtos(stock.transfer(body.getFromWarehouseId(),
				body.getToWarehouseId(), body.getDate(), body.getNote(), lines(body.getLines())))));
	}

	private static List<StockLine> lines(List<StockLineInputDto> lines) {
		return lines.stream()
			.map(line -> new StockLine(line.getProductId(), Documents.quantity(line.getQuantity())))
			.toList();
	}

	private static WarehouseRefDto ref(Warehouse warehouse) {
		return new WarehouseRefDto(warehouse.id(), warehouse.name());
	}

	private static StockProductDto product(Item item) {
		return new StockProductDto(item.id(), item.reference(), item.name(), ProductUnitDto.fromValue(item.unit()));
	}

	private static StockItemDto toDto(Stock stock) {
		return new StockItemDto(product(stock.product()), Documents.quantity(stock.onHand()),
				Documents.quantity(stock.reserved()), Documents.quantity(stock.incoming()),
				Documents.quantity(stock.available()));
	}

	private static List<StockMovementDto> toDtos(List<MovementView> views) {
		return views.stream().map(view -> {
			StockMovement movement = view.movement();
			var dto = new StockMovementDto(movement.id(), movement.date(),
					StockMovementKindDto.fromValue(movement.kind().code()), product(view.product()),
					ref(view.warehouse()), Documents.quantity(movement.quantity()), movement.isVoided(),
					movement.createdAt().atOffset(ZoneOffset.UTC));
			dto.setDocument(movement.documentId().map(id -> Documents.ref(id, movement.documentNumber())).orElse(null));
			dto.setNote(movement.note().orElse(null));
			return dto;
		}).toList();
	}

}
