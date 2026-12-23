package com.norte.accounting.application;

import com.norte.accounting.domain.JournalEntry.Source;
import com.norte.invoicing.InvoiceIssued;
import com.norte.invoicing.InvoicePaymentsChanged;
import com.norte.purchasing.SupplierInvoiceRegistered;
import com.norte.purchasing.SupplierInvoiceVoided;
import com.norte.purchasing.SupplierPaymentsChanged;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Contabiliza lo que pasa en las facturas (paso 5.2). */
@Component
class JournalEvents {

	private final JournalSync sync;

	JournalEvents(JournalSync sync) {
		this.sync = sync;
	}

	@ApplicationModuleListener
	void on(InvoiceIssued event) {
		sync.sync(new Source(Source.Kind.INVOICE, event.invoiceId()));
	}

	@ApplicationModuleListener
	void on(InvoicePaymentsChanged event) {
		sync.sync(new Source(Source.Kind.INVOICE, event.invoiceId()));
	}

	@ApplicationModuleListener
	void on(SupplierInvoiceRegistered event) {
		sync.sync(new Source(Source.Kind.SUPPLIER_INVOICE, event.supplierInvoiceId()));
	}

	@ApplicationModuleListener
	void on(SupplierInvoiceVoided event) {
		sync.sync(new Source(Source.Kind.SUPPLIER_INVOICE, event.supplierInvoiceId()));
	}

	@ApplicationModuleListener
	void on(SupplierPaymentsChanged event) {
		sync.sync(new Source(Source.Kind.SUPPLIER_INVOICE, event.supplierInvoiceId()));
	}

}
