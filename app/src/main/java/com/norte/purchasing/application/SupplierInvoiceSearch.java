package com.norte.purchasing.application;

import java.util.List;

import com.norte.shared.application.search.SearchProvider;
import com.norte.shared.application.search.SearchProvider.Hit;
import com.norte.shared.domain.access.BusinessModule;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.access.TenantAccess;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.stereotype.Component;

/** Facturas de proveedor por número (nuestro o suyo) o proveedor en la paleta de comandos (paso 4.2). */
@Component
class SupplierInvoiceSearch implements SearchProvider {

	private final SupplierInvoiceService invoices;

	SupplierInvoiceSearch(SupplierInvoiceService invoices) {
		this.invoices = invoices;
	}

	@Override
	public int order() {
		return 52;
	}

	@Override
	public boolean available(TenantAccess access) {
		return access.hasModule(BusinessModule.PURCHASING) && access.can(Permission.SUPPLIER_INVOICE_READ);
	}

	@Override
	public List<Hit> search(String query, int limit) {
		return invoices.list(SupplierInvoiceService.Filter.ALL, query, null, limit, ScrollPosition.keyset())
			.stream()
			.map(invoice -> new Hit("supplier_invoice", invoice.id(), invoice.supplierNumber(), invoice.partyName(),
					null))
			.toList();
	}

}
