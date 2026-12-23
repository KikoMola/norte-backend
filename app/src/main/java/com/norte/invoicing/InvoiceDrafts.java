package com.norte.invoicing;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.norte.shared.application.pricing.LinePricing.LineInput;

/** API pública de {@code invoicing} para otros módulos (paso 3.6): facturar un pedido sin conocer la factura por dentro. */
public interface InvoiceDrafts {

	/** Crea un borrador con fecha de hoy, en la serie por defecto y con la forma de pago del cliente. */
	UUID create(NewDraft draft);

	/** Número de cada factura; un borrador aparece con el número vacío y una que no existe no aparece. */
	Map<UUID, Optional<String>> numbers(Collection<UUID> invoiceIds);

	record NewDraft(UUID customerId, boolean equivalenceSurcharge, String notes, List<LineInput> lines) {
	}

}
