package com.norte.crm.application;

import java.util.UUID;

import com.norte.shared.application.jobs.TenantJobRequest;

/**
 * Trabajo de JobRunr que avisa por correo al responsable de una actividad (paso 2.7).
 * @param remindAt instante ISO-8601 para el que se programó; si la actividad ya tiene otro, el aviso no se envía
 */
public record ActivityReminder(UUID tenantId, UUID activityId, String remindAt) implements TenantJobRequest {

	@Override
	public Class<ActivityReminderHandler> getJobRequestHandler() {
		return ActivityReminderHandler.class;
	}

}
