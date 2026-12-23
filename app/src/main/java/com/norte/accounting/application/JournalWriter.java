package com.norte.accounting.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.norte.accounting.domain.JournalEntry;
import com.norte.accounting.domain.JournalEntry.Kind;
import com.norte.accounting.domain.JournalEntry.Origin;
import com.norte.accounting.domain.JournalEntryLine;
import com.norte.accounting.domain.JournalEntryLine.Amount;
import com.norte.accounting.domain.JournalEntryRepository;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.documents.DocumentNumbering;
import com.norte.shared.application.settings.CompanySettingsService;

import org.springframework.stereotype.Component;

/** Escribe asientos en el diario: numera, respeta lo cerrado y no deja que se cierre a la vez. */
@Component
class JournalWriter {

	private final JournalEntryRepository entries;

	private final Ledger ledger;

	private final DocumentNumbering numbering;

	private final CompanySettingsService settings;

	private final Clock clock;

	JournalWriter(JournalEntryRepository entries, Ledger ledger, DocumentNumbering numbering,
			CompanySettingsService settings, Clock clock) {
		this.entries = entries;
		this.ledger = ledger;
		this.numbering = numbering;
		this.settings = settings;
		this.clock = clock;
	}

	/** Hasta qué día está cerrado; nadie más escribe ni cierra hasta el final de la transacción. */
	Optional<LocalDate> lock() {
		return ledger.lock();
	}

	/** En la fecha pedida o, si está cerrada, el primer día abierto. */
	JournalEntry post(LocalDate date, Kind kind, String description, Origin origin, List<Amount> amounts) {
		LocalDate firstOpen = lock().map(closed -> closed.plusDays(1)).orElse(LocalDate.MIN);
		return write(date.isBefore(firstOpen) ? firstOpen : date, kind, description, origin, amounts);
	}

	/** En esa fecha, aunque esté cerrada: solo para los asientos del propio cierre. */
	JournalEntry write(LocalDate date, Kind kind, String description, Origin origin, List<Amount> amounts) {
		return entries.saveAndFlush(JournalEntry.post(TenantContext.requireTenantId(),
				numbering.next(DocumentNumbering.Prefix.AS, date), settings.current().fiscalYearOf(date), date, kind,
				description, origin, amounts, clock.instant()));
	}

	JournalEntry reverse(JournalEntry entry) {
		return post(entry.date(), Kind.REVERSAL, "Anula " + entry.number() + ": " + entry.description(),
				Origin.reversalOf(entry), JournalEntryLine.opposite(entry.amounts()));
	}

}
