package com.norte.treasury.application;

import java.util.UUID;

import com.norte.shared.application.TenantSeeder;
import com.norte.treasury.domain.Direction;

import org.springframework.stereotype.Component;

/** Al dar de alta un tenant, o al repetir el alta, trae los vencimientos de las facturas que ya hubiera (paso 4.3). */
@Component
class DueItemSeeder implements TenantSeeder {

	private final DueItemSync sync;

	DueItemSeeder(DueItemSync sync) {
		this.sync = sync;
	}

	@Override
	public void seed(UUID tenantId, String tenantName) {
		for (Direction direction : Direction.values()) {
			sync.source(direction).ids().forEach(id -> sync.sync(direction, id));
		}
	}

}
