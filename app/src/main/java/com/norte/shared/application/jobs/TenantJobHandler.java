package com.norte.shared.application.jobs;

import com.norte.shared.application.TenantContext;
import org.jobrunr.jobs.lambdas.JobRequestHandler;

/**
 * Manejador de un {@link TenantJobRequest}: restaura el tenant del trabajo antes de {@link #handle}, así que las
 * transacciones que se abran dentro ven solo sus filas (RLS) y los logs llevan su {@code tenantId} (paso 2.1).
 */
public abstract class TenantJobHandler<T extends TenantJobRequest> implements JobRequestHandler<T> {

	@Override
	public final void run(T request) throws Exception {
		TenantContext.callAs(request.tenantId(), () -> {
			handle(request);
			return null;
		});
	}

	protected abstract void handle(T request) throws Exception;

}
