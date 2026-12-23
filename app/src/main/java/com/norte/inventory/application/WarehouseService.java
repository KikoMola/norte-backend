package com.norte.inventory.application;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.norte.inventory.domain.Warehouse;
import com.norte.inventory.domain.WarehouseRepository;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Almacenes (paso 7.1). Siempre hay uno principal. */
@Service
public class WarehouseService {

	private static final UUID NO_WAREHOUSE = new UUID(0, 0);

	private final WarehouseRepository warehouses;

	private final StockBalances balances;

	private final Clock clock;

	WarehouseService(WarehouseRepository warehouses, StockBalances balances, Clock clock) {
		this.warehouses = warehouses;
		this.balances = balances;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<Warehouse> list() {
		return warehouses.findAllOrdered();
	}

	@Transactional(readOnly = true)
	public Warehouse get(UUID id) {
		return warehouses.findById(id)
			.orElseThrow(() -> new NotFoundException("warehouse.not_found", "No existe el almacén"));
	}

	@Transactional
	public Warehouse create(WarehouseInput input) {
		var check = new Violations();
		String name = name(check, input.name(), NO_WAREHOUSE);
		String address = check.optional("address", input.address(), 200);
		check.throwIfAny();
		if (input.byDefault()) {
			stepDownCurrent();
		}
		return warehouses.saveAndFlush(
				new Warehouse(TenantContext.requireTenantId(), name, address, input.byDefault(), clock.instant()));
	}

	@Transactional
	public Warehouse update(UUID id, WarehouseInput input, long expectedVersion) {
		Warehouse warehouse = get(id);
		StaleVersionException.check(expectedVersion, warehouse.version());
		var check = new Violations();
		String name = name(check, input.name(), id);
		String address = check.optional("address", input.address(), 200);
		if (input.archived() && (input.byDefault() || warehouse.isDefault())) {
			check.add("archived", "warehouse.default", "El almacén principal no se puede archivar.");
		}
		else if (warehouse.isDefault() && !input.byDefault()) {
			check.add("isDefault", "warehouse.default", "Para cambiar el principal, marca otro.");
		}
		else if (input.archived() && balances.hasStock(id)) {
			check.add("archived", "warehouse.not_empty", "Antes hay que vaciarlo: aún tiene existencias.");
		}
		check.throwIfAny();
		if (input.byDefault() && !warehouse.isDefault()) {
			stepDownCurrent();
		}
		warehouse.update(name, address, input.byDefault(), input.archived(), clock.instant());
		return warehouses.saveAndFlush(warehouse);
	}

	private void stepDownCurrent() {
		warehouses.findByByDefaultTrue().ifPresent(Warehouse::stepDown);
		warehouses.flush();
	}

	private String name(Violations check, String raw, UUID id) {
		String name = check.required("name", raw, 100);
		if (name != null && warehouses.existsByName(name, id)) {
			check.add("name", "warehouse.name.duplicate", "Ya hay un almacén con ese nombre.");
		}
		return name;
	}

	/** Un almacén tal como llega, sin validar. */
	public record WarehouseInput(String name, String address, boolean byDefault, boolean archived) {
	}

}
