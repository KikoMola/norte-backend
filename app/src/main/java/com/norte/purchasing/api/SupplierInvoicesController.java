package com.norte.purchasing.api;

import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import com.norte.contract.api.SupplierInvoicesApi;
import com.norte.contract.model.DocumentDueDto;
import com.norte.contract.model.InvoicePaymentDto;
import com.norte.contract.model.InvoicePaymentInputDto;
import com.norte.contract.model.InvoicePaymentStatusDto;
import com.norte.contract.model.InvoiceTotalsDto;
import com.norte.contract.model.PartyRefDto;
import com.norte.contract.model.SupplierInvoiceDto;
import com.norte.contract.model.SupplierInvoiceInputDto;
import com.norte.contract.model.SupplierInvoicePageDto;
import com.norte.contract.model.SupplierInvoiceStatusDto;
import com.norte.contract.model.SupplierInvoiceSummaryDto;
import com.norte.purchasing.application.SupplierInvoiceService;
import com.norte.purchasing.application.SupplierInvoiceService.Filter;
import com.norte.purchasing.application.SupplierInvoiceService.SupplierInvoiceInput;
import com.norte.purchasing.application.SupplierInvoiceService.SupplierInvoiceView;
import com.norte.purchasing.domain.SupplierInvoice;
import com.norte.shared.api.DateCursor;
import com.norte.shared.api.Documents;
import com.norte.shared.api.ETags;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.domain.access.Permission;

import org.springframework.data.domain.Window;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Facturas de proveedor (paso 4.2). */
@RestController
class SupplierInvoicesController implements SupplierInvoicesApi {

	private static final DateCursor CURSOR = new DateCursor("issueDate");

	private final SupplierInvoiceService invoices;

	private final CompanySettingsService settings;

	SupplierInvoicesController(SupplierInvoiceService invoices, CompanySettingsService settings) {
		this.invoices = invoices;
		this.settings = settings;
	}

	@Override
	@RequiresPermission(Permission.SUPPLIER_INVOICE_READ)
	public ResponseEntity<SupplierInvoicePageDto> listSupplierInvoices(String cursor, Integer limit, String q,
			String status, UUID supplierId) {
		Filter filter = Filter.fromParameter(status == null ? "all" : status)
			.orElseThrow(() -> new InvalidParameterException("Filtro no admitido: " + status));
		Window<SupplierInvoice> window = invoices.list(filter, q, supplierId, limit == null ? 25 : limit,
				CURSOR.decode(cursor));
		LocalDate today = settings.today();
		return ResponseEntity.ok(new SupplierInvoicePageDto(window.stream().map(invoice -> {
			var dto = new SupplierInvoiceSummaryDto(invoice.id(), invoice.number(), status(invoice),
					new PartyRefDto(invoice.partyId(), invoice.partyName()), invoice.supplierNumber(),
					invoice.issueDate(), Documents.money(invoice.total()), Documents.money(invoice.outstanding()),
					paymentStatus(invoice), invoice.isOverdue(today));
			dto.setNextDueDate(invoice.nextDue().map(due -> due.date()).orElse(null));
			return dto;
		}).toList(), CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.SUPPLIER_INVOICE_EDIT)
	public ResponseEntity<SupplierInvoiceDto> createSupplierInvoice(SupplierInvoiceInputDto body,
			UUID idempotencyKey) {
		SupplierInvoiceView view = invoices.create(toInput(body));
		return ResponseEntity.created(URI.create("/api/v1/supplier-invoices/" + view.invoice().id()))
			.eTag(ETags.of(view.invoice().version()))
			.body(toDto(view));
	}

	@Override
	@RequiresPermission(Permission.SUPPLIER_INVOICE_READ)
	public ResponseEntity<SupplierInvoiceDto> getSupplierInvoice(UUID supplierInvoiceId) {
		return respond(invoices.get(supplierInvoiceId), HttpStatus.OK);
	}

	@Override
	@RequiresPermission(Permission.SUPPLIER_INVOICE_EDIT)
	public ResponseEntity<SupplierInvoiceDto> updateSupplierInvoice(String ifMatch, UUID supplierInvoiceId,
			SupplierInvoiceInputDto body) {
		return respond(invoices.update(supplierInvoiceId, toInput(body), ETags.parse(ifMatch)), HttpStatus.OK);
	}

	@Override
	@RequiresPermission(Permission.SUPPLIER_INVOICE_EDIT)
	public ResponseEntity<Void> deleteSupplierInvoice(UUID supplierInvoiceId) {
		invoices.delete(supplierInvoiceId);
		return ResponseEntity.noContent().build();
	}

	@Override
	@RequiresPermission(Permission.SUPPLIER_INVOICE_EDIT)
	public ResponseEntity<SupplierInvoiceDto> registerSupplierInvoice(String ifMatch, UUID supplierInvoiceId,
			UUID idempotencyKey) {
		return respond(invoices.register(supplierInvoiceId, ETags.parse(ifMatch)), HttpStatus.OK);
	}

	@Override
	@RequiresPermission(Permission.SUPPLIER_INVOICE_EDIT)
	public ResponseEntity<SupplierInvoiceDto> voidSupplierInvoice(String ifMatch, UUID supplierInvoiceId) {
		return respond(invoices.voidInvoice(supplierInvoiceId, ETags.parse(ifMatch)), HttpStatus.OK);
	}

	@Override
	@RequiresPermission(Permission.SUPPLIER_INVOICE_PAY)
	public ResponseEntity<SupplierInvoiceDto> paySupplierInvoice(UUID supplierInvoiceId, InvoicePaymentInputDto body,
			UUID idempotencyKey) {
		return respond(invoices.pay(supplierInvoiceId, body.getPaidOn(), Documents.euros("amount", body.getAmount()),
				body.getPaymentMethodId(), body.getNote()), HttpStatus.CREATED);
	}

	@Override
	@RequiresPermission(Permission.SUPPLIER_INVOICE_PAY)
	public ResponseEntity<SupplierInvoiceDto> removeSupplierInvoicePayment(UUID supplierInvoiceId, UUID paymentId) {
		return respond(invoices.removePayment(supplierInvoiceId, paymentId), HttpStatus.OK);
	}

	private ResponseEntity<SupplierInvoiceDto> respond(SupplierInvoiceView view, HttpStatus status) {
		return ResponseEntity.status(status).eTag(ETags.of(view.invoice().version())).body(toDto(view));
	}

	private static SupplierInvoiceInput toInput(SupplierInvoiceInputDto body) {
		return new SupplierInvoiceInput(body.getSupplierId(), body.getSupplierNumber(), body.getIssueDate(),
				body.getPurchaseOrderId(), body.getPaymentMethodId(), body.getWithholdingTaxTypeId(), body.getNotes(),
				Documents.lineInputs(body.getLines()));
	}

	private static SupplierInvoiceStatusDto status(SupplierInvoice invoice) {
		return SupplierInvoiceStatusDto.fromValue(invoice.status().code());
	}

	private static InvoicePaymentStatusDto paymentStatus(SupplierInvoice invoice) {
		if (!invoice.paid().isPositive()) {
			return InvoicePaymentStatusDto.UNPAID;
		}
		return invoice.outstanding().isPositive() ? InvoicePaymentStatusDto.PARTIAL : InvoicePaymentStatusDto.PAID;
	}

	private SupplierInvoiceDto toDto(SupplierInvoiceView view) {
		SupplierInvoice invoice = view.invoice();
		var totals = view.totals();
		var dto = new SupplierInvoiceDto(invoice.id(), invoice.number(), status(invoice),
				new PartyRefDto(invoice.partyId(), invoice.partyName()), invoice.supplierNumber(), invoice.issueDate(),
				invoice.lines().stream().map(Documents::line).toList(),
				totals.taxes().stream().map(Documents::tax).toList(),
				new InvoiceTotalsDto(Documents.money(totals.base()), Documents.money(totals.vat()),
						Documents.money(totals.surcharge()), Documents.money(totals.withholding()),
						Documents.money(totals.total()), Documents.money(invoice.paid()),
						Documents.money(invoice.outstanding())),
				paymentStatus(invoice), invoice.isOverdue(settings.today()),
				invoice.dues().stream().map(due -> new DocumentDueDto(due.date(), Documents.money(due.amount()))).toList(),
				view.payments().stream().map(payment -> {
					var item = new InvoicePaymentDto(payment.id(), payment.paidOn(), Documents.money(payment.amount()));
					item.setPaymentMethodId(payment.paymentMethodId().orElse(null));
					item.setNote(payment.note().orElse(null));
					return item;
				}).toList(), invoice.createdAt().atOffset(ZoneOffset.UTC), invoice.updatedAt().atOffset(ZoneOffset.UTC));
		dto.setPurchaseOrder(view.order() == null ? null : Documents.ref(view.order().id(), view.order().number()));
		dto.setPaymentMethodId(invoice.paymentMethodId().orElse(null));
		dto.setWithholdingTaxTypeId(invoice.withholdingTaxTypeId().orElse(null));
		dto.setNotes(invoice.notes().orElse(null));
		dto.setRegisteredAt(invoice.registeredAt().map(at -> at.atOffset(ZoneOffset.UTC)).orElse(null));
		return dto;
	}

}
