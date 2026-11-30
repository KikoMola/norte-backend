package com.norte.shared.application.tax;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.norte.shared.application.TenantSeeder;
import com.norte.shared.application.tax.TaxTypeService.RateInput;
import com.norte.shared.application.tax.TaxTypeService.TaxTypeInput;
import com.norte.shared.domain.tax.TaxTypeRepository;

import org.springframework.stereotype.Component;

/**
 * Tipos impositivos iniciales en el alta de tenant (pasos 1.1 y 1.12): los tipos de IVA de la península y Baleares
 * con su recargo de equivalencia, y las retenciones de IRPF más habituales. Cada tenant los ajusta después en Ajustes.
 * Idempotente: si el tenant ya tiene tipos, no toca nada.
 *
 * <p>Los tramos empiezan cuando entró en vigor el porcentaje actual (el 21 % y el 10 %, el 1 de septiembre de 2012).
 * Una factura anterior a esa fecha no encontraría tramo y habría que añadir el que regía entonces.
 */
@Component
class TaxTypeSeeder implements TenantSeeder {

	private static final LocalDate SEPTEMBER_2012 = LocalDate.of(2012, 9, 1);

	private static final List<TaxTypeInput> INITIAL = List.of(
			new TaxTypeInput("vat", "IVA general", true, List.of(new RateInput(SEPTEMBER_2012, "21", "5.2"))),
			new TaxTypeInput("vat", "IVA reducido", false, List.of(new RateInput(SEPTEMBER_2012, "10", "1.4"))),
			new TaxTypeInput("vat", "IVA superreducido", false, List.of(new RateInput(SEPTEMBER_2012, "4", "0.5"))),
			new TaxTypeInput("vat", "Exento de IVA", false, List.of(new RateInput(SEPTEMBER_2012, "0", null))),
			new TaxTypeInput("withholding", "IRPF profesionales", true,
					List.of(new RateInput(LocalDate.of(2015, 7, 12), "15", null))),
			new TaxTypeInput("withholding", "IRPF nuevos profesionales", false,
					List.of(new RateInput(LocalDate.of(2015, 1, 1), "7", null))),
			new TaxTypeInput("withholding", "IRPF alquileres", false,
					List.of(new RateInput(LocalDate.of(2016, 1, 1), "19", null))));

	private final TaxTypeRepository types;

	private final TaxTypeService service;

	TaxTypeSeeder(TaxTypeRepository types, TaxTypeService service) {
		this.types = types;
		this.service = service;
	}

	@Override
	public void seed(UUID tenantId, String tenantName) {
		if (types.count() == 0) {
			INITIAL.forEach(service::create);
		}
	}

}
