package com.norte.sales.api;

import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import com.norte.contract.api.QuotesApi;
import com.norte.contract.model.DownloadLinkDto;
import com.norte.contract.model.PartyRefDto;
import com.norte.contract.model.QuoteDto;
import com.norte.contract.model.QuoteInputDto;
import com.norte.contract.model.QuotePageDto;
import com.norte.contract.model.QuoteRejectionDto;
import com.norte.contract.model.QuoteSendInputDto;
import com.norte.contract.model.QuoteStatusDto;
import com.norte.contract.model.QuoteSummaryDto;
import com.norte.sales.application.QuoteService;
import com.norte.sales.application.QuoteService.Filter;
import com.norte.sales.application.QuoteService.QuoteInput;
import com.norte.sales.application.QuoteService.QuoteView;
import com.norte.sales.domain.Quote;
import com.norte.shared.api.DateCursor;
import com.norte.shared.api.Documents;
import com.norte.shared.api.ETags;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.application.documents.DocumentDelivery.Link;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.domain.access.Permission;

import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Presupuestos (paso 3.3). */
@RestController
class QuotesController implements QuotesApi {

	private static final DateCursor CURSOR = new DateCursor("issueDate");

	private final QuoteService quotes;

	private final CompanySettingsService settings;

	QuotesController(QuoteService quotes, CompanySettingsService settings) {
		this.quotes = quotes;
		this.settings = settings;
	}

	@Override
	@RequiresPermission(Permission.QUOTE_READ)
	public ResponseEntity<QuotePageDto> listQuotes(String cursor, Integer limit, String q, String status,
			UUID customerId) {
		Filter filter = Filter.fromParameter(status == null ? "open" : status)
			.orElseThrow(() -> new InvalidParameterException("Filtro no admitido: " + status));
		Window<Quote> window = quotes.list(filter, q, customerId, limit == null ? 25 : limit, CURSOR.decode(cursor));
		LocalDate today = settings.today();
		return ResponseEntity.ok(new QuotePageDto(window.stream()
			.map(quote -> new QuoteSummaryDto(quote.id(), quote.number(), status(quote), quote.isExpired(today),
					new PartyRefDto(quote.partyId(), quote.partyName()), quote.issueDate(), quote.validUntil(),
					Documents.money(quote.total())))
			.toList(), CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.QUOTE_EDIT)
	public ResponseEntity<QuoteDto> createQuote(QuoteInputDto body, UUID idempotencyKey) {
		QuoteView view = quotes.create(toInput(body));
		return ResponseEntity.created(URI.create("/api/v1/quotes/" + view.quote().id()))
			.eTag(ETags.of(view.quote().version()))
			.body(toDto(view));
	}

	@Override
	@RequiresPermission(Permission.QUOTE_READ)
	public ResponseEntity<QuoteDto> getQuote(UUID quoteId) {
		return respond(quotes.get(quoteId));
	}

	@Override
	@RequiresPermission(Permission.QUOTE_EDIT)
	public ResponseEntity<QuoteDto> updateQuote(String ifMatch, UUID quoteId, QuoteInputDto body) {
		return respond(quotes.update(quoteId, toInput(body), ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.QUOTE_EDIT)
	public ResponseEntity<Void> deleteQuote(UUID quoteId) {
		quotes.delete(quoteId);
		return ResponseEntity.noContent().build();
	}

	@Override
	@RequiresPermission(Permission.QUOTE_READ)
	public ResponseEntity<DownloadLinkDto> getQuotePdf(UUID quoteId) {
		Link link = quotes.pdf(quoteId);
		return ResponseEntity.ok(new DownloadLinkDto(link.url(), link.expiresAt().atOffset(ZoneOffset.UTC)));
	}

	@Override
	@RequiresPermission(Permission.QUOTE_EDIT)
	public ResponseEntity<QuoteDto> sendQuote(UUID quoteId, QuoteSendInputDto body, UUID idempotencyKey) {
		return respond(
				quotes.send(quoteId, !Boolean.FALSE.equals(body.getByEmail()), body.getTo(), body.getMessage()));
	}

	@Override
	@RequiresPermission({ Permission.QUOTE_EDIT, Permission.SALES_ORDER_EDIT })
	public ResponseEntity<QuoteDto> acceptQuote(String ifMatch, UUID quoteId, UUID idempotencyKey) {
		return respond(quotes.accept(quoteId, ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.QUOTE_EDIT)
	public ResponseEntity<QuoteDto> rejectQuote(String ifMatch, UUID quoteId, QuoteRejectionDto body) {
		return respond(quotes.reject(quoteId, body.getReason(), ETags.parse(ifMatch)));
	}

	private static ResponseEntity<QuoteDto> respond(QuoteView view) {
		return ResponseEntity.ok().eTag(ETags.of(view.quote().version())).body(toDto(view));
	}

	private static QuoteInput toInput(QuoteInputDto body) {
		return new QuoteInput(body.getCustomerId(), body.getIssueDate(), body.getValidUntil(), body.getOpportunityId(),
				Boolean.TRUE.equals(body.getEquivalenceSurcharge()), body.getNotes(),
				Documents.lineInputs(body.getLines()));
	}

	private static QuoteStatusDto status(Quote quote) {
		return QuoteStatusDto.fromValue(quote.status().code());
	}

	private static QuoteDto toDto(QuoteView view) {
		Quote quote = view.quote();
		var dto = new QuoteDto(quote.id(), quote.number(), status(quote), view.expired(),
				new PartyRefDto(quote.partyId(), quote.partyName()), quote.issueDate(), quote.validUntil(),
				quote.equivalenceSurcharge(), quote.lines().stream().map(Documents::line).toList(),
				view.totals().taxes().stream().map(Documents::tax).toList(), Documents.totals(view.totals()),
				quote.createdAt().atOffset(ZoneOffset.UTC), quote.updatedAt().atOffset(ZoneOffset.UTC));
		dto.setOpportunityId(quote.opportunityId().orElse(null));
		dto.setNotes(quote.notes().orElse(null));
		dto.setSalesOrder(view.order() == null ? null : Documents.ref(view.order().id(), view.order().number()));
		dto.setRejectionReason(quote.rejectionReason().orElse(null));
		dto.setSentAt(quote.sentAt().map(at -> at.atOffset(ZoneOffset.UTC)).orElse(null));
		dto.setSentTo(quote.sentTo().orElse(null));
		dto.setClosedAt(quote.closedAt().map(at -> at.atOffset(ZoneOffset.UTC)).orElse(null));
		return dto;
	}

}
