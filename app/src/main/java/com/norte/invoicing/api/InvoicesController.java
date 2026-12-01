package com.norte.invoicing.api;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import com.norte.contract.api.InvoicesApi;
import com.norte.contract.model.DownloadLinkDto;
import com.norte.contract.model.InvoiceCustomerDto;
import com.norte.contract.model.InvoiceDraftInputDto;
import com.norte.contract.model.InvoiceDto;
import com.norte.contract.model.InvoiceDueDto;
import com.norte.contract.model.InvoiceEventActorDto;
import com.norte.contract.model.InvoiceEventDto;
import com.norte.contract.model.InvoiceEventKindDto;
import com.norte.contract.model.InvoiceLineDto;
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
import com.norte.contract.model.InvoiceTaxKindDto;
import com.norte.contract.model.InvoiceTaxLineDto;
import com.norte.contract.model.InvoiceTotalsDto;
import com.norte.contract.model.MoneyDto;
import com.norte.contract.model.PageInfoDto;
import com.norte.contract.model.PostalAddressDto;
import com.norte.contract.model.ProductUnitDto;
import com.norte.invoicing.application.InvoiceDelivery;
import com.norte.invoicing.application.InvoiceService;
import com.norte.invoicing.application.InvoiceService.DraftInput;
import com.norte.invoicing.application.InvoiceService.InvoiceView;
import com.norte.invoicing.application.InvoiceService.LineInput;
import com.norte.invoicing.application.InvoiceService.PaymentInput;
import com.norte.invoicing.application.InvoiceService.Status;
import com.norte.invoicing.domain.Invoice;
import com.norte.invoicing.domain.InvoiceCalculator.TaxLine;
import com.norte.invoicing.domain.InvoiceLine.LineData;
import com.norte.shared.api.ETags;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.error.ValidationException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.data.domain.KeysetScrollPosition;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Facturas (pasos 1.15 a 1.17). */
@RestController
class InvoicesController implements InvoicesApi {

	private static final String PATH = "/api/v1/invoices/";

	private static final JsonMapper JSON = JsonMapper.builder().build();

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
		Window<Invoice> window = invoices.list(filter, q, limit == null ? 25 : limit, decode(cursor));
		LocalDate today = invoices.today();
		var pageInfo = new PageInfoDto(window.hasNext());
		if (window.hasNext() && !window.isEmpty()) {
			pageInfo.setNextCursor(encode((KeysetScrollPosition) window.positionAt(window.size() - 1)));
		}
		List<InvoiceSummaryDto> items = window.getContent().stream().map(invoice -> summary(invoice, today)).toList();
		return ResponseEntity.ok(new InvoicePageDto(items, pageInfo));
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
		var input = new PaymentInput(body.getPaidOn(), euros("amount", body.getAmount()), body.getPaymentMethodId(),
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
			.map(entry -> new InvoiceSummaryFiguresMonthlyInnerDto(entry.getKey().toString(), money(entry.getValue())))
			.toList();
		return ResponseEntity.ok(new InvoiceSummaryFiguresDto(figures.month().toString(),
				money(figures.invoicedThisMonth()), figures.invoicesThisMonth(), money(figures.outstanding()),
				money(figures.overdue()), figures.overdueCount(), monthly));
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
		List<LineInput> lines = body.getLines() == null ? List.of() : body.getLines().stream().map(line -> {
			BigDecimal quantity;
			try {
				quantity = line.getQuantity() == null ? null : new BigDecimal(line.getQuantity());
			}
			catch (NumberFormatException ex) {
				quantity = null;
			}
			return new LineInput(line.getProductId(), line.getDescription(), quantity,
					line.getUnit() == null ? null : line.getUnit().getValue(), euros("unitPrice", line.getUnitPrice()),
					line.getDiscount() == null ? null : new BigDecimal(line.getDiscount()), line.getTaxTypeId());
		}).toList();
		return new DraftInput(body.getSeriesId(), body.getIssueDate(), body.getCustomerId(), body.getPaymentMethodId(),
				body.getWithholdingTaxTypeId(), Boolean.TRUE.equals(body.getEquivalenceSurcharge()), body.getNotes(),
				lines);
	}

	/** Los importes van en euros; otra moneda es un 422. */
	private static BigDecimal euros(String field, MoneyDto money) {
		if (money == null) {
			return null;
		}
		if (!"EUR".equals(money.getCurrency())) {
			throw ValidationException.of(field + ".currency", "currency.unsupported", "El importe va en euros.");
		}
		return new BigDecimal(money.getAmount());
	}

	private InvoiceDto toDto(InvoiceView view) {
		Invoice invoice = view.invoice();
		LocalDate today = invoices.today();
		var dto = new InvoiceDto(invoice.id(), InvoiceStatusDto.fromValue(invoice.status().code()),
				new InvoiceSeriesRefDto(view.series().id(), view.series().code()), invoice.issueDate(), customer(view),
				invoice.equivalenceSurcharge(), invoice.lines().stream().map(InvoicesController::toDto).toList(),
				view.taxes().stream().map(InvoicesController::toDto).toList(), totals(invoice),
				paymentStatus(invoice), invoice.isOverdue(today),
				invoice.dues().stream().map(due -> new InvoiceDueDto(due.date(), money(due.amount()))).toList(),
				view.payments().stream().map(payment -> {
					var p = new InvoicePaymentDto(payment.id(), payment.paidOn(), money(payment.amount()));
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
				money(invoice.total()), money(invoice.outstanding()), paymentStatus(invoice), invoice.isOverdue(today));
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
					address(c.addressLine1(), c.addressLine2(), c.postalCode(), c.city(), c.province(), c.country()));
			dto.setEmail(c.email());
			return dto;
		}
		var live = view.liveCustomer().orElseThrow();
		var dto = new InvoiceCustomerDto(live.id(), live.name(), live.taxId(), address(live.addressLine1(),
				live.addressLine2(), live.postalCode(), live.city(), live.province(), live.country()));
		dto.setEmail(live.email());
		return dto;
	}

	private static PostalAddressDto address(String line1, String line2, String postalCode, String city,
			String province, String country) {
		var dto = new PostalAddressDto(country == null ? "ES" : country);
		dto.setLine1(line1);
		dto.setLine2(line2);
		dto.setPostalCode(postalCode);
		dto.setCity(city);
		dto.setProvince(province);
		return dto;
	}

	private static InvoiceLineDto toDto(LineData line) {
		var dto = new InvoiceLineDto(line.description(), line.quantity().stripTrailingZeros().toPlainString(),
				ProductUnitDto.fromValue(line.unit()), new MoneyDto(line.unitPrice().toPlainString(), "EUR"),
				line.taxTypeId(), line.vatRate().toPlainString(), line.surchargeRate().toPlainString(),
				money(line.base()));
		dto.setProductId(line.productId());
		dto.setDiscount(line.discount().isZero() ? null : line.discount().toPlainString());
		return dto;
	}

	private static InvoiceTaxLineDto toDto(TaxLine tax) {
		return new InvoiceTaxLineDto(InvoiceTaxKindDto.fromValue(tax.kind().code()), tax.rate().toPlainString(),
				money(tax.base()), money(tax.amount()));
	}

	private static InvoiceTotalsDto totals(Invoice invoice) {
		return new InvoiceTotalsDto(money(invoice.base()), money(invoice.vat()), money(invoice.surcharge()),
				money(invoice.withholding()), money(invoice.total()), money(invoice.paid()), money(invoice.outstanding()));
	}

	private static InvoicePaymentStatusDto paymentStatus(Invoice invoice) {
		return InvoicePaymentStatusDto.fromValue(invoice.paymentStatus().name().toLowerCase(java.util.Locale.ROOT));
	}

	/** Importe en céntimos: «1210.00». */
	private static MoneyDto money(Money money) {
		return new MoneyDto(money.rounded().amount().setScale(2).toPlainString(), "EUR");
	}

	/** Cursor opaco: fecha, alta e id de la última fila, en JSON y Base64 URL-safe. */
	static String encode(KeysetScrollPosition position) {
		var payload = new LinkedHashMap<String, Object>();
		payload.put("d", String.valueOf(position.getKeys().get("issueDate")));
		payload.put("c", String.valueOf(position.getKeys().get("createdAt")));
		payload.put("id", String.valueOf(position.getKeys().get("id")));
		return Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(payload));
	}

	static ScrollPosition decode(String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return ScrollPosition.keyset();
		}
		try {
			JsonNode node = JSON.readTree(Base64.getUrlDecoder().decode(cursor));
			var keys = new LinkedHashMap<String, Object>();
			keys.put("issueDate", LocalDate.parse(node.path("d").asString()));
			keys.put("createdAt", java.time.Instant.parse(node.path("c").asString()));
			keys.put("id", UUID.fromString(node.path("id").asString()));
			return ScrollPosition.forward(keys);
		}
		catch (IllegalArgumentException | JacksonException | java.time.format.DateTimeParseException ex) {
			throw new InvalidParameterException("El cursor no es válido para esta consulta.");
		}
	}

}
