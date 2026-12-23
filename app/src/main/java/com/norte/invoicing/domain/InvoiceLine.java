package com.norte.invoicing.domain;

import java.util.UUID;

import com.norte.shared.domain.pricing.DocumentLine;
import com.norte.shared.domain.pricing.LineData;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * Línea de una factura (paso 1.13). En un borrador lleva los porcentajes vigentes en su fecha; al emitir quedan
 * congelados con la factura.
 */
@Entity
@Table(schema = "invoicing", name = "invoice_line")
public class InvoiceLine extends DocumentLine {

	protected InvoiceLine() {
	}

	InvoiceLine(UUID tenantId, int position, LineData data) {
		super(tenantId, position, data);
	}

}
