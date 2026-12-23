package com.norte.sales.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import com.norte.crm.Opportunities;
import com.norte.sales.application.SalesDocuments.Valid;
import com.norte.sales.domain.Quote;
import com.norte.sales.domain.Quote.Details;
import com.norte.sales.domain.Quote.Status;
import com.norte.sales.domain.QuoteRepository;
import com.norte.sales.domain.SalesOrder;
import com.norte.sales.domain.SalesOrderRepository;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.documents.DocumentDelivery;
import com.norte.shared.application.documents.DocumentDelivery.Link;
import com.norte.shared.application.documents.DocumentLists;
import com.norte.shared.application.documents.DocumentNumbering;
import com.norte.shared.application.documents.DocumentPdf;
import com.norte.shared.application.pricing.LinePricing.LineInput;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Presupuestos (paso 3.3): se escriben, se envían y, si el cliente acepta, se convierten en pedido. */
@Service
public class QuoteService {

	private static final Set<String> OPEN = Set.of(Status.DRAFT.code(), Status.SENT.code());

	private final QuoteRepository quotes;

	private final SalesOrderRepository orders;

	private final SalesOrderService orderService;

	private final SalesDocuments documents;

	private final Opportunities opportunities;

	private final DocumentNumbering numbering;

	private final DocumentDelivery delivery;

	private final CompanySettingsService settings;

	private final Clock clock;

	QuoteService(QuoteRepository quotes, SalesOrderRepository orders, SalesOrderService orderService,
			SalesDocuments documents, Opportunities opportunities, DocumentNumbering numbering,
			DocumentDelivery delivery, CompanySettingsService settings, Clock clock) {
		this.quotes = quotes;
		this.orders = orders;
		this.orderService = orderService;
		this.documents = documents;
		this.opportunities = opportunities;
		this.numbering = numbering;
		this.delivery = delivery;
		this.settings = settings;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public Window<Quote> list(Filter filter, String query, UUID customerId, int limit, ScrollPosition position) {
		Specification<Quote> spec = filter.matching()
			.and(DocumentLists.containing(query, "number", "partyName"))
			.and(DocumentLists.with("partyId", customerId));
		return quotes.findBy(spec, q -> q.sortBy(DocumentLists.ORDER).limit(limit).scroll(position));
	}

	@Transactional(readOnly = true)
	public QuoteView get(UUID id) {
		return view(find(id));
	}

	@Transactional
	public QuoteView create(QuoteInput input) {
		Details details = validate(input);
		String number = numbering.next(DocumentNumbering.Prefix.P, details.header().issueDate());
		return view(quotes
			.saveAndFlush(Quote.create(TenantContext.requireTenantId(), number, details, clock.instant())));
	}

	@Transactional
	public QuoteView update(UUID id, QuoteInput input, long expectedVersion) {
		Quote quote = findOpen(id);
		StaleVersionException.check(expectedVersion, quote.version());
		quote.update(validate(input), clock.instant());
		return view(quotes.saveAndFlush(quote));
	}

	@Transactional
	public void delete(UUID id) {
		Quote quote = find(id);
		if (quote.status() != Status.DRAFT) {
			throw new ConflictException("quote.not_draft", "Solo se puede borrar un presupuesto sin enviar");
		}
		quotes.delete(quote);
	}

	/** Lo envía por correo o, sin él, solo lo marca como enviado (se ha entregado en mano, por ejemplo). */
	@Transactional
	public QuoteView send(UUID id, boolean byEmail, String to, String message) {
		Quote quote = findOpen(id);
		String address = byEmail
				? delivery.send("quote", pdf(quote), quote.issueDate(), quote.validUntil(), to, message) : null;
		quote.send(address, clock.instant());
		return view(quotes.saveAndFlush(quote));
	}

	/** El cliente acepta: nace el pedido con las mismas líneas y precios, con fecha de hoy. */
	@Transactional
	public QuoteView accept(UUID id, long expectedVersion) {
		Quote quote = findOpen(id);
		StaleVersionException.check(expectedVersion, quote.version());
		quote.accept(clock.instant());
		quote = quotes.saveAndFlush(quote);
		orderService.createFrom(quote);
		return view(quote);
	}

	@Transactional
	public QuoteView reject(UUID id, String reason, long expectedVersion) {
		Quote quote = findOpen(id);
		StaleVersionException.check(expectedVersion, quote.version());
		var check = new Violations();
		String text = check.optional("reason", reason, 500);
		check.throwIfAny();
		quote.reject(text, clock.instant());
		return view(quotes.saveAndFlush(quote));
	}

	@Transactional(readOnly = true)
	public Link pdf(UUID id) {
		return delivery.link(pdf(find(id)));
	}

	private DocumentPdf.Document pdf(Quote quote) {
		return documents.pdf("PRESUPUESTO", quote, List.of("Fecha: " + DocumentPdf.date(quote.issueDate()),
				"Válido hasta: " + DocumentPdf.date(quote.validUntil())), quote.lines());
	}

	private Quote find(UUID id) {
		return quotes.findById(id)
			.orElseThrow(() -> new NotFoundException("quote.not_found", "No existe el presupuesto"));
	}

	private Quote findOpen(UUID id) {
		Quote quote = find(id);
		if (quote.isClosed()) {
			throw new ConflictException("quote.closed", "El cliente ya ha contestado a este presupuesto");
		}
		return quote;
	}

	private QuoteView view(Quote quote) {
		return new QuoteView(quote, documents.totals(quote, quote.lines()), quote.isExpired(settings.today()),
				orders.findByQuoteId(quote.id()).orElse(null));
	}

	private Details validate(QuoteInput input) {
		var check = new Violations();
		if (input.validUntil() == null) {
			check.add("validUntil", "required", "Este campo es obligatorio.");
		}
		else if (input.issueDate() != null && input.validUntil().isBefore(input.issueDate())) {
			check.add("validUntil", "quote.valid_until.before_date", "No puede ser anterior a la fecha del presupuesto.");
		}
		if (input.opportunityId() != null && !opportunities.exists(input.opportunityId())) {
			check.add("opportunityId", "activity.opportunity.invalid", "La oportunidad no existe.");
		}
		Optional<Valid> valid = documents.validate(check, "issueDate", input.customerId(), input.issueDate(),
				input.equivalenceSurcharge(), input.notes(), input.lines());
		check.throwIfAny();
		Valid document = valid.orElseThrow();
		return new Details(document.header(), input.validUntil(), input.opportunityId(), document.priced().lines(),
				document.priced().totals());
	}

	/** Qué presupuestos lista. */
	public enum Filter {

		OPEN, ACCEPTED, REJECTED, ALL;

		public static Optional<Filter> fromParameter(String parameter) {
			return Stream.of(values()).filter(value -> value.name().toLowerCase(Locale.ROOT).equals(parameter)).findFirst();
		}

		Specification<Quote> matching() {
			return switch (this) {
				case OPEN -> (root, criteria, cb) -> root.get("status").in(QuoteService.OPEN);
				case ACCEPTED -> DocumentLists.with("status", Status.ACCEPTED.code());
				case REJECTED -> DocumentLists.with("status", Status.REJECTED.code());
				case ALL -> Specification.unrestricted();
			};
		}

	}

	/** Un presupuesto tal como llega, sin validar. */
	public record QuoteInput(UUID customerId, LocalDate issueDate, LocalDate validUntil, UUID opportunityId,
			boolean equivalenceSurcharge, String notes, List<LineInput> lines) {
	}

	/** @param order el pedido que nació al aceptarlo, o {@code null} */
	public record QuoteView(Quote quote, Totals totals, boolean expired, SalesOrder order) {
	}

}
