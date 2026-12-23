package com.norte.treasury.application;

import com.norte.invoicing.InvoiceIssued;
import com.norte.invoicing.InvoicePaymentsChanged;
import com.norte.purchasing.SupplierInvoiceRegistered;
import com.norte.purchasing.SupplierInvoiceVoided;
import com.norte.purchasing.SupplierPaymentsChanged;
import com.norte.treasury.domain.Direction;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Mantiene los vencimientos al día con lo que pasa en las facturas (paso 4.3). */
@Component
class DueItemEvents {

	private final DueItemSync sync;

	DueItemEvents(DueItemSync sync) {
		this.sync = sync;
	}

	@ApplicationModuleListener
	void on(InvoiceIssued event) {
		sync.sync(Direction.RECEIVABLE, event.invoiceId());
	}

	@ApplicationModuleListener
	void on(InvoicePaymentsChanged event) {
		sync.sync(Direction.RECEIVABLE, event.invoiceId());
	}

	@ApplicationModuleListener
	void on(SupplierInvoiceRegistered event) {
		sync.sync(Direction.PAYABLE, event.supplierInvoiceId());
	}

	@ApplicationModuleListener
	void on(SupplierInvoiceVoided event) {
		sync.sync(Direction.PAYABLE, event.supplierInvoiceId());
	}

	@ApplicationModuleListener
	void on(SupplierPaymentsChanged event) {
		sync.sync(Direction.PAYABLE, event.supplierInvoiceId());
	}

}
