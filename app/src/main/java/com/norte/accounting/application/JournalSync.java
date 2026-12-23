package com.norte.accounting.application;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.norte.accounting.domain.Account;
import com.norte.accounting.domain.AccountRepository;
import com.norte.accounting.domain.ChartOfAccounts;
import com.norte.accounting.domain.JournalEntry;
import com.norte.accounting.domain.JournalEntry.Kind;
import com.norte.accounting.domain.JournalEntry.Origin;
import com.norte.accounting.domain.JournalEntry.Source;
import com.norte.accounting.domain.JournalEntryLine.Amount;
import com.norte.accounting.domain.JournalEntryRepository;
import com.norte.catalog.Products;
import com.norte.catalog.Products.Item;
import com.norte.invoicing.IssuedInvoices;
import com.norte.purchasing.SupplierInvoices;
import com.norte.shared.application.documents.PostedInvoices;
import com.norte.shared.application.documents.PostedInvoices.PostedInvoice;
import com.norte.shared.application.documents.PostedInvoices.Settlement;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.pricing.LineData;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Asientos automáticos (paso 5.2): deja contabilizada una factura con sus cobros o pagos, y anula lo que ya no esté. Se
 * puede repetir sin que cambie nada.
 */
@Service
public class JournalSync {

	private final IssuedInvoices issued;

	private final SupplierInvoices received;

	private final Products products;

	private final AccountRepository accounts;

	private final JournalEntryRepository entries;

	private final JournalWriter writer;

	JournalSync(IssuedInvoices issued, SupplierInvoices received, Products products, AccountRepository accounts,
			JournalEntryRepository entries, JournalWriter writer) {
		this.issued = issued;
		this.received = received;
		this.products = products;
		this.accounts = accounts;
		this.entries = entries;
		this.writer = writer;
	}

	@Transactional
	public void syncAll() {
		for (Source.Kind kind : Source.Kind.values()) {
			invoices(kind).ids().forEach(id -> sync(new Source(kind, id)));
		}
	}

	@Transactional
	public void sync(Source source) {
		Map<String, UUID> chart = accounts.findByCodeIn(ChartOfAccounts.AUTOMATIC)
			.stream()
			.collect(Collectors.toMap(Account::code, Account::id));
		if (chart.isEmpty()) {
			// Un tenant de antes del módulo: el alta crea el plan y contabiliza lo que hubiera.
			return;
		}
		// Bloquea antes de mirar: dos eventos de la misma factura no la contabilizan dos veces.
		writer.lock();
		Optional<PostedInvoice> found = invoices(source.kind()).find(source.id());
		Set<UUID> settled = found.stream()
			.flatMap(invoice -> invoice.settlements().stream())
			.map(Settlement::id)
			.collect(Collectors.toSet());
		for (JournalEntry entry : entries.findStanding(source.kind().code(), source.id())) {
			boolean stands = found.isPresent() && entry.settlementId().map(settled::contains).orElse(true);
			if (!stands) {
				writer.reverse(entry);
			}
		}
		found.ifPresent(invoice -> post(source, invoice, chart));
	}

	private void post(Source source, PostedInvoice invoice, Map<String, UUID> chart) {
		String of = invoice.externalNumber() + " · " + invoice.partyName();
		if (!entries.existsFor(source.kind().code(), source.id(), null)) {
			write(source, null, invoice.date(), "Factura " + of,
					PostingRules.invoice(source.kind(), invoice, stocked(invoice)), chart);
		}
		String verb = source.kind() == Source.Kind.INVOICE ? "Cobro " : "Pago ";
		for (Settlement settlement : invoice.settlements()) {
			if (!entries.existsFor(source.kind().code(), source.id(), settlement.id())) {
				write(source, settlement.id(), settlement.date(), verb + of,
						PostingRules.settlement(source.kind(), settlement), chart);
			}
		}
	}

	private void write(Source source, UUID settlementId, LocalDate date, String description,
			Map<String, Money> amounts, Map<String, UUID> chart) {
		if (amounts.isEmpty()) {
			return;
		}
		writer.post(date, Kind.AUTOMATIC, description, new Origin(source, settlementId, null),
				amounts.entrySet()
					.stream()
					.map(entry -> new Amount(chart.get(entry.getKey()), entry.getValue()))
					.toList());
	}

	private Set<UUID> stocked(PostedInvoice invoice) {
		Set<UUID> ids = invoice.lines()
			.stream()
			.map(LineData::productId)
			.filter(Objects::nonNull)
			.collect(Collectors.toSet());
		return products.find(ids)
			.values()
			.stream()
			.filter(Item::stocked)
			.map(Item::id)
			.collect(Collectors.toSet());
	}

	private PostedInvoices invoices(Source.Kind kind) {
		return kind == Source.Kind.INVOICE ? issued : received;
	}

}
