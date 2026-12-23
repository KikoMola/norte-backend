package com.norte.invoicing.api;

import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.norte.contract.api.InvoicesApi;
import com.norte.contract.model.DownloadLinkDto;
import com.norte.contract.model.InvoiceCustomerDto;
import com.norte.contract.model.InvoiceDraftInputDto;
import com.norte.contract.model.InvoiceDto;
import com.norte.contract.model.DocumentDueDto;
import com.norte.contract.model.InvoiceEventActorDto;
import com.norte.contract.model.InvoiceEventDto;
import com.norte.contract.model.InvoiceEventKindDto;
import com.norte.contract.model.InvoicePageDto;
import com.norte.contract.model.InvoicePaymentDto;
import com.norte.contract.model.InvoicePaymentInputDto;
import com.norte.contract.model.InvoicePaymentStatusDto;
import com.norte.contract.model.InvoiceSendInputDto;
import com.norte.contract.model.InvoiceSeriesDto;
import com.norte.contract.model.InvoiceSeriesListDto;
import com.norte.contract.model.InvoiceSeriesRefDto;
import com.norte.contract.model.InvoiceStatusDto;
import com.norte.contract.model.InvoiceSummaryCustomerDto;
import com.norte.contract.model.InvoiceSummaryDto;
import com.norte.contract.model.InvoiceSummaryFiguresDto;
import com.norte.contract.model.InvoiceSummaryFiguresMonthlyInnerDto;
import com.norte.contract.model.InvoiceTotalsDto;
import com.norte.invoicing.application.InvoiceDelivery;
import com.norte.invoicing.application.InvoiceService;
import com.norte.invoicing.application.InvoiceService.DraftInput;
import com.norte.invoicing.application.InvoiceService.InvoiceView;
import com.norte.invoicing.application.InvoiceService.PaymentInput;
import com.norte.invoicing.application.InvoiceService.Status;
import com.norte.invoicing.domain.Invoice;
import com.norte.shared.api.DateCursor;
import com.norte.shared.api.Documents;
import com.norte.shared.api.ETags;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.access.Permission;

import org.springframework.data.domain.Window;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Facturas (pasos 1.15 a 1.17). */
@RestController
class InvoicesController implements InvoicesApi {

	private static final String PATH = "/api/v1/invoices/";

	private static final DateCursor CURSOR = new DateCursor("issueDate");

	private final InvoiceService invoices;

	private final InvoiceDelivery delivery;

	InvoicesController(InvoiceService invoices, InvoiceDelivery delivery) {
		this.invoices = invoices;
		this.delivery = delivery;
	}

	@Override
	@RequiresPermission(Permission.INVOICE_READ)
	public ResponseEntity<InvoicePageDto> listInvoices(String cursor, Integer limit, String q, String status) {
		Status filter = Status.fromParameter(status == null ? "all" : status)
			.orElseThrow(() -> new InvalidParameterException("Filtro no admitido: " + status));
		Window<Invoice> window = invoices.list(filter, q, limit == null ? 25 : limit, CURSOR.decode(cursor));
		LocalDate today = invoices.today();
		List<InvoiceSummaryDto> items = window.getContent().stream().map(invoice -> summary(invoice, today)).toList();
		return ResponseEntity.ok(new InvoicePageDto(items, CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.INVOICE_EDIT)
	public ResponseEntity<InvoiceDto> createInvoice(InvoiceDraftInputDto body, UUID idempotencyKey) {
		InvoiceView view = invoices.create(toInput(body));
		return ResponseEntity.created(URI.create(PATH + view.invoice().id()))
			.eTag(ETags.of(view.invoice().version()))
			.body(toDto(view));
	}

	@Override
	@RequiresPermission(Permission.INVOICE_READ)
	public ResponseEntity<InvoiceDto> getInvoice(UUID invoiceId) {
		return response(invoices.get(invoiceId), HttpStatus.OK);
	}

	@Override
	@RequiresPermission(Permission.INVOICE_EDIT)
	public ResponseEntity<InvoiceDto> updateInvoice(String ifMatch, UUID invoiceId, InvoiceDraftInputDto body) {
		return response(invoices.update(invoiceId, toInput(body), ETags.parse(ifMatch)), HttpStatus.OK);
	}

	@Override
	@RequiresPermission(Permission.INVOICE_EDIT)
	public ResponseEntity<Void> deleteInvoice(UUID invoiceId) {
		invoices.delete(invoiceId);
		return ResponseEntity.noContent().build();
	}

	@Override
	@RequiresPermission(Permission.INVOICE_ISSUE)
	public ResponseEntity<InvoiceDto> issueInvoice(String ifMatch, UUID invoiceId, UUID idempotencyKey) {
		return response(invoices.issue(invoiceId, ETags.parse(ifMatch)), HttpStatus.OK);
	}

	@Override
	@RequiresPermission(Permission.INVOICE_READ)
	public ResponseEntity<DownloadLinkDto> getInvoicePdf(UUID invoiceId) {
		InvoiceDelivery.Link link = delivery.pdf(invoiceId);
		return ResponseEntity.ok(new DownloadLinkDto(link.url(), link.expiresAt().atOffset(ZoneOffset.UTC)));
	}

	@Override
	@RequiresPermission(Permission.INVOICE_SEND)
	public ResponseEntity<InvoiceDto> sendInvoice(UUID invoiceId, InvoiceSendInputDto body, UUID idempotencyKey) {
		return response(delivery.send(invoiceId, body.getTo(), body.getMessage()), HttpStatus.OK);
	}

	@Override
	@RequiresPermission(Permission.INVOICE_COLLECT)
	public ResponseEntity<InvoiceDto> collectInvoice(UUID invoiceId, InvoicePaymentInputDto body,
			UUID idempotencyKey) {
		var input = new PaymentInput(body.getPaidOn(), Documents.euros("amount", body.getAmount()), body.getPaymentMethodId(),
				body.getNote());
		return response(invoices.collect(invoiceId, input), HttpStatus.CREATED);
	}

	@Override
	@RequiresPermission(Permission.INVOICE_COLLECT)
	public ResponseEntity<InvoiceDto> removeInvoicePayment(UUID invoiceId, UUID paymentId) {
		return response(invoices.removePayment(invoiceId, paymentId), HttpStatus.OK);
	}

	@Override
	@RequiresPermission(Permission.INVOICE_READ)
	public ResponseEntity<InvoiceSummaryFiguresDto> getInvoiceSummary() {
		InvoiceService.Figures figures = invoices.figures();
		List<InvoiceSummaryFiguresMonthlyInnerDto> monthly = figures.monthly()
			.stream()
			.map(entry -> new InvoiceSummaryFiguresMonthlyInnerDto(entry.getKey().toString(), Documents.money(entry.getValue())))
			.toList();
		return ResponseEntity.ok(new InvoiceSummaryFiguresDto(figures.month().toString(),
				Documents.money(figures.invoicedThisMonth()), figures.invoicesThisMonth(), Documents.money(figures.outstanding()),
				Documents.money(figures.overdue()), figures.overdueCount(), monthly));
	}

	@Override
	@RequiresPermission(Permission.INVOICE_READ)
	public ResponseEntity<InvoiceSeriesListDto> listInvoiceSeries() {
		return ResponseEntity.ok(new InvoiceSeriesListDto(invoices.series()
			.stream()
			.map(series -> new InvoiceSeriesDto(series.id(), series.code(), series.name(), series.isRectifying(),
					series.isDefault()))
			.toList()));
	}

	private ResponseEntity<InvoiceDto> response(InvoiceView view, HttpStatus status) {
		return ResponseEntity.status(status).eTag(ETags.of(view.invoice().version())).body(toDto(view));
	}

	private static DraftInput toInput(InvoiceDraftInputDto body) {
		return new DraftInput(body.getSeriesId(), body.getIssueDate(), body.getCustomerId(), body.getPaymentMethodId(),
				body.getWithholdingTaxTypeId(), Boolean.TRUE.equals(body.getEquivalenceSurcharge()), body.getNotes(),
				Documents.lineInputs(body.getLines()));
	}

	private InvoiceDto toDto(InvoiceView view) {
		Invoice invoice = view.invoice();
		LocalDate today = invoices.today();
		var dto = new InvoiceDto(invoice.id(), InvoiceStatusDto.fromValue(invoice.status().code()),
				new InvoiceSeriesRefDto(view.series().id(), view.series().code()), invoice.issueDate(), customer(view),
				invoice.equivalenceSurcharge(), invoice.lines().stream().map(Documents::line).toList(),
				view.taxes().stream().map(Documents::tax).toList(), totals(invoice),
				paymentStatus(invoice), invoice.isOverdue(today),
				invoice.dues().stream().map(due -> new DocumentDueDto(due.date(), Documents.money(due.amount()))).toList(),
				view.payments().stream().map(payment -> {
					var p = new InvoicePaymentDto(payment.id(), payment.paidOn(), Documents.money(payment.amount()));
					p.setPaymentMethodId(payment.paymentMethodId().orElse(null));
					p.setNote(payment.note().orElse(null));
					return p;
				}).toList(), view.events().stream().map(event -> {
					var e = new InvoiceEventDto(InvoiceEventKindDto.fromValue(event.kind().code()),
							event.occurredAt().atOffset(ZoneOffset.UTC));
					event.userId()
						.ifPresent(id -> e.setActor(new InvoiceEventActorDto(id, event.userName().orElse(id))));
					e.setDetail(event.detail().orElse(null));
					return e;
				}).toList(), invoice.createdAt().atOffset(ZoneOffset.UTC), invoice.updatedAt().atOffset(ZoneOffset.UTC));
		dto.setNumber(invoice.fullNumber().orElse(null));
		dto.setPaymentMethodId(invoice.paymentMethodId().orElse(null));
		dto.setPaymentMethodName(invoice.paymentMethodName().orElse(null));
		dto.setWithholdingTaxTypeId(invoice.withholdingTaxTypeId().orElse(null));
		dto.setNotes(invoice.notes().orElse(null));
		dto.setHash(invoice.hash().orElse(null));
		dto.setIssuedAt(invoice.issuedAt().map(at -> at.atOffset(ZoneOffset.UTC)).orElse(null));
		dto.setSentAt(invoice.sentAt().map(at -> at.atOffset(ZoneOffset.UTC)).orElse(null));
		return dto;
	}

	private InvoiceSummaryDto summary(Invoice invoice, LocalDate today) {
		var dto = new InvoiceSummaryDto(invoice.id(), InvoiceStatusDto.fromValue(invoice.status().code()),
				invoice.issueDate(), new InvoiceSummaryCustomerDto(invoice.customerId(), invoices.customerName(invoice)),
				Documents.money(invoice.total()), Documents.money(invoice.outstanding()), paymentStatus(invoice), invoice.isOverdue(today));
		dto.setNumber(invoice.fullNumber().orElse(null));
		dto.setNextDueDate(invoice.nextDue().map(due -> due.date()).orElse(null));
		return dto;
	}

	/** El cliente congelado de una emitida o el actual de un borrador. */
	private static InvoiceCustomerDto customer(InvoiceView view) {
		Invoice invoice = view.invoice();
		if (invoice.customer().isPresent()) {
			Invoice.Customer c = invoice.customer().get();
			var dto = new InvoiceCustomerDto(invoice.customerId(), c.name(), c.taxId(),
					Documents.address(c.addressLine1(), c.addressLine2(), c.postalCode(), c.city(), c.province(), c.country()));
			dto.setEmail(c.email());
			return dto;
		}
		var live = view.liveCustomer().orElseThrow();
		var dto = new InvoiceCustomerDto(live.id(), live.name(), live.taxId(), Documents.address(live.addressLine1(),
				live.addressLine2(), live.postalCode(), live.city(), live.province(), live.country()));
		dto.setEmail(live.email());
		return dto;
	}

	private static InvoiceTotalsDto totals(Invoice invoice) {
		return new InvoiceTotalsDto(Documents.money(invoice.base()), Documents.money(invoice.vat()), Documents.money(invoice.surcharge()),
				Documents.money(invoice.withholding()), Documents.money(invoice.total()), Documents.money(invoice.paid()), Documents.money(invoice.outstanding()));
	}

	private static InvoicePaymentStatusDto paymentStatus(Invoice invoice) {
		return InvoicePaymentStatusDto.fromValue(invoice.paymentStatus().name().toLowerCase(java.util.Locale.ROOT));
	}

}
