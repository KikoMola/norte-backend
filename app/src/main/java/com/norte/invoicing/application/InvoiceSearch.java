package com.norte.invoicing.application;

import java.util.List;

import com.norte.invoicing.domain.Invoice;
import com.norte.shared.application.search.SearchProvider;
import com.norte.shared.domain.access.BusinessModule;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.access.TenantAccess;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.stereotype.Component;

/** Facturas por número o cliente en la paleta de comandos (paso 2.8), con el cliente como detalle. */
@Component
class InvoiceSearch implements SearchProvider {

	private final InvoiceService invoices;

	InvoiceSearch(InvoiceService invoices) {
		this.invoices = invoices;
	}

	@Override
	public int order() {
		return 40;
	}

	@Override
	public boolean available(TenantAccess access) {
		return access.hasModule(BusinessModule.INVOICING) && access.can(Permission.INVOICE_READ);
	}

	@Override
	public List<Hit> search(String query, int limit) {
		return invoices.list(InvoiceService.Status.ALL, query, limit, ScrollPosition.keyset())
			.getContent()
			.stream()
			.filter(invoice -> invoice.fullNumber().isPresent())
			.map(InvoiceSearch::hit)
			.toList();
	}

	private static Hit hit(Invoice invoice) {
		return new Hit("invoice", invoice.id(), invoice.fullNumber().orElseThrow(),
				invoice.customer().map(Invoice.Customer::name).orElse(null), null);
	}

}
