package com.norte.shared.application.jobs;

import com.norte.shared.application.TenantScoped;
import org.jobrunr.jobs.lambdas.JobRequest;

/**
 * Trabajo de JobRunr de un tenant (paso 2.3). Se guarda serializado en {@code jobrunr_jobs} con su {@code tenantId}, y su
 * manejador, que extiende {@link TenantJobHandler}, lo procesa con ese tenant como actual.
 *
 * <p>Todos los trabajos con datos de negocio van por aquí y no con lambdas ({@code BackgroundJob.enqueue(() -> ...)}):
 * una lambda no restaura el tenant y sus consultas no verían ninguna fila.
 */
public interface TenantJobRequest extends JobRequest, TenantScoped {

}
