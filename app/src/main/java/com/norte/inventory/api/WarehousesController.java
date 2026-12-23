package com.norte.inventory.api;

import java.net.URI;
import java.util.UUID;

import com.norte.contract.api.WarehousesApi;
import com.norte.contract.model.WarehouseDto;
import com.norte.contract.model.WarehouseInputDto;
import com.norte.contract.model.WarehouseListDto;
import com.norte.inventory.application.WarehouseService;
import com.norte.inventory.application.WarehouseService.WarehouseInput;
import com.norte.inventory.domain.Warehouse;
import com.norte.shared.api.ETags;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.access.Permission;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Almacenes (paso 7.1). */
@RestController
class WarehousesController implements WarehousesApi {

	private final WarehouseService warehouses;

	WarehousesController(WarehouseService warehouses) {
		this.warehouses = warehouses;
	}

	@Override
	@RequiresPermission(Permission.INVENTORY_READ)
	public ResponseEntity<WarehouseListDto> listWarehouses() {
		return ResponseEntity
			.ok(new WarehouseListDto(warehouses.list().stream().map(WarehousesController::toDto).toList()));
	}

	@Override
	@RequiresPermission(Permission.INVENTORY_EDIT)
	public ResponseEntity<WarehouseDto> createWarehouse(WarehouseInputDto body, UUID idempotencyKey) {
		Warehouse warehouse = warehouses.create(toInput(body));
		return ResponseEntity.created(URI.create("/api/v1/warehouses/" + warehouse.id()))
			.eTag(ETags.of(warehouse.version()))
			.body(toDto(warehouse));
	}

	@Override
	@RequiresPermission(Permission.INVENTORY_READ)
	public ResponseEntity<WarehouseDto> getWarehouse(UUID warehouseId) {
		return respond(warehouses.get(warehouseId));
	}

	@Override
	@RequiresPermission(Permission.INVENTORY_EDIT)
	public ResponseEntity<WarehouseDto> updateWarehouse(String ifMatch, UUID warehouseId, WarehouseInputDto body) {
		return respond(warehouses.update(warehouseId, toInput(body), ETags.parse(ifMatch)));
	}

	private static ResponseEntity<WarehouseDto> respond(Warehouse warehouse) {
		return ResponseEntity.ok().eTag(ETags.of(warehouse.version())).body(toDto(warehouse));
	}

	private static WarehouseInput toInput(WarehouseInputDto body) {
		return new WarehouseInput(body.getName(), body.getAddress(), Boolean.TRUE.equals(body.getIsDefault()),
				Boolean.TRUE.equals(body.getArchived()));
	}

	private static WarehouseDto toDto(Warehouse warehouse) {
		var dto = new WarehouseDto(warehouse.id(), warehouse.name(), warehouse.isDefault(), warehouse.isArchived());
		dto.setAddress(warehouse.address().orElse(null));
		return dto;
	}

}
