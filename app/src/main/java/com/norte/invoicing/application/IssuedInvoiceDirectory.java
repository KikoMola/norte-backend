package com.norte.invoicing.application;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.norte.invoicing.IssuedInvoices;
import com.norte.invoicing.application.InvoiceService.PaymentInput;
import com.norte.invoicing.domain.Invoice;
import com.norte.invoicing.domain.InvoicePaymentRepository;
import com.norte.invoicing.domain.InvoiceRepository;
import com.norte.shared.application.documents.PostedInvoices.PostedInvoice;
import com.norte.shared.application.documents.PostedInvoices.Settlement;
import com.norte.shared.application.payment.PaymentMethodService;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.PaymentMethod.Means;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link IssuedInvoices} sobre {@link InvoiceService}. */
@Service
class IssuedInvoiceDirectory implements IssuedInvoices {

	private final InvoiceService service;

	private final InvoiceRepository invoices;

	private final InvoicePaymentRepository payments;

	private final PaymentMethodService paymentMethods;

	IssuedInvoiceDirectory(InvoiceService service, InvoiceRepository invoices, InvoicePaymentRepository payments,
			PaymentMethodService paymentMethods) {
		this.service = service;
		this.invoices = invoices;
		this.payments = payments;
		this.paymentMethods = paymentMethods;
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<PostedInvoice> find(UUID invoiceId) {
		return invoices.findById(invoiceId)
			.filter(invoice -> invoice.status() == Invoice.Status.ISSUED)
			.map(invoice -> new PostedInvoice(invoice.id(), invoice.fullNumber().orElseThrow(),
					invoice.fullNumber().orElseThrow(), invoice.customerId(),
					invoice.customer().map(Invoice.Customer::name).orElseThrow(), invoice.issueDate(), invoice.lines(),
					invoice.storedTaxes(), invoice.total(), invoice.dues(),
					payments.findByInvoiceIdOrderByPaidOnAscIdAsc(invoiceId)
						.stream()
						.map(payment -> new Settlement(payment.id(), payment.paidOn(), payment.amount(),
								paymentMethods.meansOf(payment.paymentMethodId().orElse(null)).orElse(null)))
						.toList(),
					paymentMethods.meansOf(invoice.paymentMethodId().orElse(null)).orElse(Means.OTHER)));
	}

	@Override
	@Transactional(readOnly = true)
	public List<UUID> ids() {
		return invoices.findIssuedIds();
	}

	@Override
	@Transactional
	public UUID settle(UUID invoiceId, LocalDate date, Money amount, UUID paymentMethodId, String note) {
		return service.addPayment(invoiceId, new PaymentInput(date, amount.amount(), paymentMethodId, note)).id();
	}

	@Override
	@Transactional
	public void unsettle(UUID invoiceId, UUID settlementId) {
		service.removePayment(invoiceId, settlementId);
	}

}
