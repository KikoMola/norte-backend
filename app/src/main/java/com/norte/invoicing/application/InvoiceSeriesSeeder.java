package com.norte.invoicing.application;

import java.time.Clock;
import java.util.UUID;

import com.norte.invoicing.domain.InvoiceSeries;
import com.norte.invoicing.domain.InvoiceSeriesRepository;
import com.norte.shared.application.TenantSeeder;

import org.springframework.stereotype.Component;

/**
 * Series iniciales en el alta de tenant (pasos 1.1 y 1.13): «F» para las facturas, por defecto, y «R» para las
 * rectificativas. Idempotente: si el tenant ya tiene series, no toca nada.
 */
@Component
class InvoiceSeriesSeeder implements TenantSeeder {

	private final InvoiceSeriesRepository series;

	private final Clock clock;

	InvoiceSeriesSeeder(InvoiceSeriesRepository series, Clock clock) {
		this.series = series;
		this.clock = clock;
	}

	@Override
	public void seed(UUID tenantId, String tenantName) {
		if (series.count() == 0) {
			series.save(InvoiceSeries.create(tenantId, "F", "Facturas", false, true, clock.instant()));
			series.save(InvoiceSeries.create(tenantId, "R", "Rectificativas", true, true, clock.instant()));
			series.flush();
		}
	}

}
