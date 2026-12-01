package com.norte.crm.application;

import java.util.UUID;

import com.norte.shared.application.TenantSeeder;

import org.springframework.stereotype.Component;

/**
 * Etapas iniciales del embudo en el alta de tenant (paso 2.5), tenga o no el CRM contratado: así están listas si lo
 * activa después. Idempotente: si ya tiene etapas, no toca nada.
 */
@Component
class OpportunityStageSeeder implements TenantSeeder {

	private final OpportunityStageService stages;

	OpportunityStageSeeder(OpportunityStageService stages) {
		this.stages = stages;
	}

	@Override
	public void seed(UUID tenantId, String tenantName) {
		stages.seedIfEmpty();
	}

}
