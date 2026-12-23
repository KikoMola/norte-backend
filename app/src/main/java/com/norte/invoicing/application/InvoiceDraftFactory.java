package com.norte.invoicing.application;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.norte.invoicing.InvoiceDrafts;
import com.norte.invoicing.InvoiceDrafts.NewDraft;
import com.norte.invoicing.application.InvoiceService.DraftInput;
import com.norte.invoicing.domain.Invoice;
import com.norte.invoicing.domain.InvoiceRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link InvoiceDrafts} sobre {@link InvoiceService}. */
@Service
class InvoiceDraftFactory implements InvoiceDrafts {

	private final InvoiceService invoices;

	private final InvoiceRepository repository;

	InvoiceDraftFactory(InvoiceService invoices, InvoiceRepository repository) {
		this.invoices = invoices;
		this.repository = repository;
	}

	@Override
	@Transactional
	public UUID create(NewDraft draft) {
		return invoices
			.create(new DraftInput(null, invoices.today(), draft.customerId(), null, null, draft.equivalenceSurcharge(),
					draft.notes(), draft.lines()))
			.invoice()
			.id();
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, Optional<String>> numbers(Collection<UUID> invoiceIds) {
		return repository.findAllById(invoiceIds).stream().collect(Collectors.toMap(Invoice::id, Invoice::fullNumber));
	}

}
