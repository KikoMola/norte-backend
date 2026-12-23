package com.norte.purchasing.domain;

import java.util.UUID;

import com.norte.shared.domain.pricing.DocumentLine;
import com.norte.shared.domain.pricing.LineData;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Línea de una factura de proveedor. */
@Entity
@Table(schema = "purchasing", name = "supplier_invoice_line")
public class SupplierInvoiceLine extends DocumentLine {

	protected SupplierInvoiceLine() {
	}

	SupplierInvoiceLine(UUID tenantId, int position, LineData data) {
		super(tenantId, position, data);
	}

}
