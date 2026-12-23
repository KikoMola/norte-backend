package com.norte.inventory.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.norte.catalog.Products;
import com.norte.catalog.Products.Item;
import com.norte.inventory.domain.StockMovement;
import com.norte.inventory.domain.StockMovement.Kind;
import com.norte.inventory.domain.StockMovementRepository;
import com.norte.inventory.domain.Warehouse;
import com.norte.purchasing.PendingReceipts;
import com.norte.sales.PendingDeliveries;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.documents.DocumentLists;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.NotFoundException;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Existencias, recuentos y traspasos (pasos 7.1 y 7.3). */
@Service
public class StockService {

	private static final int MAX_PRODUCTS = 5000;

	private final StockBalances balances;

	private final StockMovementRepository movements;

	private final WarehouseService warehouses;

	private final Products products;

	private final PendingDeliveries deliveries;

	private final PendingReceipts receipts;

	private final Clock clock;

	StockService(StockBalances balances, StockMovementRepository movements, WarehouseService warehouses,
			Products products, PendingDeliveries deliveries, PendingReceipts receipts, Clock clock) {
		this.balances = balances;
		this.movements = movements;
		this.warehouses = warehouses;
		this.products = products;
		this.deliveries = deliveries;
		this.receipts = receipts;
		this.clock = clock;
	}

	/** @param onlyShort solo los que no tienen bastante para lo comprometido */
	@Transactional(readOnly = true)
	public StockPage list(String query, boolean onlyShort, int limit) {
		List<Stock> found = stock(products.searchStocked(query, MAX_PRODUCTS)).stream()
			.filter(stock -> !onlyShort || stock.available().signum() < 0)
			.limit(limit + 1L)
			.toList();
		return new StockPage(found.stream().limit(limit).toList(), found.size() > limit);
	}

	@Transactional(readOnly = true)
	public ProductStock product(UUID productId) {
		Item item = products.find(List.of(productId)).get(productId);
		if (item == null || !item.stocked()) {
			throw new NotFoundException("stock.product.not_found", "No existe o no es un producto que se almacene");
		}
		Map<UUID, BigDecimal> quantities = balances.byWarehouse(productId);
		var byWarehouse = new LinkedHashMap<Warehouse, BigDecimal>();
		for (Warehouse warehouse : warehouses.list()) {
			BigDecimal quantity = quantities.getOrDefault(warehouse.id(), BigDecimal.ZERO);
			if (!warehouse.isArchived() || quantity.signum() != 0) {
				byWarehouse.put(warehouse, quantity);
			}
		}
		return new ProductStock(stock(List.of(item)).getFirst(), byWarehouse);
	}

	private List<Stock> stock(List<Item> items) {
		Map<UUID, BigDecimal> onHand = balances.byProduct();
		Map<UUID, BigDecimal> reserved = deliveries.byProduct();
		Map<UUID, BigDecimal> incoming = receipts.byProduct();
		return items.stream()
			.map(item -> new Stock(item, onHand.getOrDefault(item.id(), BigDecimal.ZERO),
					reserved.getOrDefault(item.id(), BigDecimal.ZERO), incoming.getOrDefault(item.id(), BigDecimal.ZERO)))
			.toList();
	}

	@Transactional(readOnly = true)
	public Window<StockMovement> movements(UUID productId, UUID warehouseId, Kind kind, int limit,
			ScrollPosition position) {
		Specification<StockMovement> spec = DocumentLists.<StockMovement>with("productId", productId)
			.and(DocumentLists.with("warehouseId", warehouseId))
			.and(DocumentLists.with("kind", kind == null ? null : kind.code()));
		return movements.findBy(spec, q -> q.sortBy(DocumentLists.ORDER).limit(limit).scroll(position));
	}

	/** Los movimientos con el nombre de su producto y su almacén. */
	@Transactional(readOnly = true)
	public List<MovementView> views(List<StockMovement> list) {
		Map<UUID, Item> items = products.find(list.stream().map(StockMovement::productId).collect(Collectors.toSet()));
		Map<UUID, Warehouse> places = warehouses.list()
			.stream()
			.collect(Collectors.toMap(Warehouse::id, Function.identity()));
		return list.stream()
			.map(movement -> new MovementView(movement, items.get(movement.productId()),
					places.get(movement.warehouseId())))
			.toList();
	}

	/** Deja el saldo en lo contado y apunta la diferencia. */
	@Transactional
	public List<MovementView> adjust(UUID warehouseId, LocalDate date, String rawNote, List<StockLine> lines) {
		var check = new Violations();
		String note = common(check, date, rawNote);
		usable(check, "warehouseId", warehouseId);
		SortedMap<UUID, StockLine> valid = validate(check, lines, false);
		check.throwIfAny();
		var created = new ArrayList<StockMovement>();
		for (StockLine line : valid.values()) {
			BigDecimal difference = line.quantity().subtract(balances.lock(warehouseId, line.productId()));
			if (difference.signum() != 0) {
				created.add(StockMovement.manual(TenantContext.requireTenantId(), warehouseId, line.productId(), date,
						Kind.ADJUSTMENT, difference, note, clock.instant()));
			}
		}
		return save(created);
	}

	@Transactional
	public List<MovementView> transfer(UUID from, UUID to, LocalDate date, String rawNote, List<StockLine> lines) {
		var check = new Violations();
		String note = common(check, date, rawNote);
		usable(check, "fromWarehouseId", from);
		usable(check, "toWarehouseId", to);
		if (from != null && from.equals(to)) {
			check.add("toWarehouseId", "stock_transfer.same_warehouse", "Tiene que ser otro almacén.");
		}
		SortedMap<UUID, StockLine> valid = validate(check, lines, true);
		check.throwIfAny();
		var created = new ArrayList<StockMovement>();
		for (StockLine line : valid.values()) {
			// Los dos saldos en el mismo orden vayan hacia donde vayan: dos traspasos cruzados no se bloquean entre sí.
			Stream.of(from, to).sorted().forEach(warehouse -> balances.lock(warehouse, line.productId()));
			if (line.quantity().compareTo(balances.lock(from, line.productId())) > 0) {
				check.add("lines[" + lines.indexOf(line) + "].quantity", "stock.insufficient", "No hay tanto en el almacén.");
				continue;
			}
			UUID tenant = TenantContext.requireTenantId();
			created.add(StockMovement.manual(tenant, from, line.productId(), date, Kind.TRANSFER,
					line.quantity().negate(), note, clock.instant()));
			created.add(StockMovement.manual(tenant, to, line.productId(), date, Kind.TRANSFER, line.quantity(), note,
					clock.instant()));
		}
		check.throwIfAny();
		return save(created);
	}

	private List<MovementView> save(List<StockMovement> created) {
		movements.saveAllAndFlush(created);
		created.forEach(movement -> balances.add(movement.warehouseId(), movement.productId(), movement.quantity()));
		return views(created);
	}

	private static String common(Violations check, LocalDate date, String rawNote) {
		if (date == null) {
			check.add("date", "required", "Este campo es obligatorio.");
		}
		return check.optional("note", rawNote, 200);
	}

	private void usable(Violations check, String field, UUID warehouseId) {
		if (warehouses.list().stream().noneMatch(found -> found.id().equals(warehouseId) && !found.isArchived())) {
			check.add(field, "warehouse.invalid", "El almacén no existe o está archivado.");
		}
	}

	/** Por producto, para bloquear siempre en el mismo orden. */
	private SortedMap<UUID, StockLine> validate(Violations check, List<StockLine> lines, boolean positive) {
		var valid = new TreeMap<UUID, StockLine>();
		if (lines == null || lines.isEmpty()) {
			check.add("lines", "required", "Hace falta al menos un producto.");
			return valid;
		}
		Map<UUID, Item> items = products
			.find(lines.stream().map(StockLine::productId).filter(Objects::nonNull).collect(Collectors.toSet()));
		for (int i = 0; i < lines.size(); i++) {
			StockLine line = lines.get(i);
			Item item = line.productId() == null ? null : items.get(line.productId());
			if (item == null || !item.stocked() || valid.containsKey(line.productId())) {
				check.add("lines[" + i + "].productId", "stock.product.invalid",
						"El producto no existe, no se almacena o está repetido.");
				continue;
			}
			valid.put(line.productId(), line);
			if (line.quantity() == null || line.quantity().signum() < (positive ? 1 : 0)
					|| line.quantity().stripTrailingZeros().scale() > 4) {
				check.add("lines[" + i + "].quantity", "quantity.negative",
						positive ? "La cantidad tiene que ser mayor que cero." : "La cantidad no puede ser negativa.");
			}
		}
		return valid;
	}

	/** Un producto y su cantidad: la contada o la que se traspasa. */
	public record StockLine(UUID productId, BigDecimal quantity) {
	}

	public record Stock(Item product, BigDecimal onHand, BigDecimal reserved, BigDecimal incoming) {

		public BigDecimal available() {
			return onHand.subtract(reserved);
		}

	}

	public record StockPage(List<Stock> items, boolean hasMore) {
	}

	public record ProductStock(Stock stock, Map<Warehouse, BigDecimal> byWarehouse) {
	}

	public record MovementView(StockMovement movement, Item product, Warehouse warehouse) {
	}

}
