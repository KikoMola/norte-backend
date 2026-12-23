package com.norte.inventory.application;

import java.time.Clock;
import java.util.UUID;

import com.norte.inventory.domain.Warehouse;
import com.norte.inventory.domain.WarehouseRepository;
import com.norte.shared.application.TenantSeeder;

import org.springframework.stereotype.Component;

/** Almacén principal en el alta de tenant (paso 7.1). Idempotente. */
@Component
class WarehouseSeeder implements TenantSeeder {

	private final WarehouseRepository warehouses;

	private final Clock clock;

	WarehouseSeeder(WarehouseRepository warehouses, Clock clock) {
		this.warehouses = warehouses;
		this.clock = clock;
	}

	@Override
	public void seed(UUID tenantId, String tenantName) {
		if (warehouses.count() == 0) {
			warehouses.saveAndFlush(new Warehouse(tenantId, "Almacén principal", null, true, clock.instant()));
		}
	}

}
