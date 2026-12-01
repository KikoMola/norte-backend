package com.norte.crm.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.norte.crm.domain.Activity;
import org.jobrunr.scheduling.JobRequestScheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Programa y cancela los recordatorios de las actividades en JobRunr (paso 2.7). El id del trabajo se guarda en la
 * actividad dentro de la transacción, pero JobRunr escribe en sus tablas con su propia conexión, así que el trabajo se
 * crea (y el anterior se borra) solo cuando la transacción se confirma: si se deshace, no queda ningún aviso suelto.
 */
@Component
class ActivityReminders {

	private static final Logger log = LoggerFactory.getLogger(ActivityReminders.class);

	private final JobRequestScheduler jobs;

	private final Clock clock;

	ActivityReminders(JobRequestScheduler jobs, Clock clock) {
		this.jobs = jobs;
		this.clock = clock;
	}

	/** Deja el recordatorio como corresponde a la actividad tal como queda: cancela el anterior y programa uno nuevo. */
	void sync(Activity activity) {
		Optional<UUID> previous = activity.reminderJobId();
		UUID next = activity.needsReminder(clock.instant()) ? UUID.randomUUID() : null;
		activity.reminderScheduled(next);
		Instant at = activity.remindAt().orElse(null);
		ActivityReminder request = next == null ? null
				: new ActivityReminder(activity.tenantId(), activity.id(), at.toString());
		afterCommit(() -> {
			previous.ifPresent(this::cancel);
			if (request != null) {
				jobs.schedule(next, at, request);
			}
		});
	}

	/** La actividad se borra: su aviso pendiente también. */
	void cancel(Activity activity) {
		activity.reminderJobId().ifPresent(id -> afterCommit(() -> cancel(id)));
	}

	private void cancel(UUID jobId) {
		try {
			jobs.delete(jobId, "La actividad ha cambiado");
		}
		catch (RuntimeException ex) {
			// Ya se ejecutó o ya no existe: no hay nada que cancelar.
			log.debug("Reminder job {} could not be deleted: {}", jobId, ex.getMessage());
		}
	}

	private static void afterCommit(Runnable action) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			action.run();
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

			@Override
			public void afterCommit() {
				action.run();
			}

		});
	}

}
