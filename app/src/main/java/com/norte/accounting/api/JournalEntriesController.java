package com.norte.accounting.api;

import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import com.norte.accounting.application.JournalService;
import com.norte.accounting.application.JournalService.EntryView;
import com.norte.accounting.application.JournalService.Filter;
import com.norte.accounting.application.JournalService.LineInput;
import com.norte.accounting.domain.JournalEntry;
import com.norte.contract.api.JournalEntriesApi;
import com.norte.contract.model.DocumentRefDto;
import com.norte.contract.model.JournalEntryDto;
import com.norte.contract.model.JournalEntryInputDto;
import com.norte.contract.model.JournalEntryKindDto;
import com.norte.contract.model.JournalEntryLineDto;
import com.norte.contract.model.JournalEntryPageDto;
import com.norte.contract.model.JournalSourceDto;
import com.norte.contract.model.JournalSourceKindDto;
import com.norte.shared.api.DateCursor;
import com.norte.shared.api.Documents;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.access.Permission;

import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Asientos y libro diario (pasos 5.2 y 5.3). */
@RestController
class JournalEntriesController implements JournalEntriesApi {

	private static final DateCursor CURSOR = new DateCursor("issueDate");

	private final JournalService journal;

	JournalEntriesController(JournalService journal) {
		this.journal = journal;
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_READ)
	public ResponseEntity<JournalEntryPageDto> listJournalEntries(String cursor, Integer limit, String q,
			LocalDate from, LocalDate to, String kind) {
		Filter filter = Filter.fromParameter(kind == null ? "all" : kind)
			.orElseThrow(() -> new InvalidParameterException("Filtro no admitido: " + kind));
		Window<JournalEntry> window = journal.list(filter, q, from, to, limit == null ? 25 : limit,
				CURSOR.decode(cursor));
		return ResponseEntity.ok(new JournalEntryPageDto(
				journal.views(window.getContent()).stream().map(JournalEntriesController::toDto).toList(),
				CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_EDIT)
	public ResponseEntity<JournalEntryDto> createJournalEntry(JournalEntryInputDto body, UUID idempotencyKey) {
		return created(journal.create(body.getDate(), body.getDescription(),
				body.getLines()
					.stream()
					.map(line -> new LineInput(line.getAccountId(), Documents.euros("debit", line.getDebit()),
							Documents.euros("credit", line.getCredit())))
					.toList()));
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_READ)
	public ResponseEntity<JournalEntryDto> getJournalEntry(UUID journalEntryId) {
		return ResponseEntity.ok(toDto(journal.get(journalEntryId)));
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_EDIT)
	public ResponseEntity<JournalEntryDto> reverseJournalEntry(UUID journalEntryId, UUID idempotencyKey) {
		return created(journal.reverse(journalEntryId));
	}

	private static ResponseEntity<JournalEntryDto> created(EntryView view) {
		return ResponseEntity.created(URI.create("/api/v1/journal-entries/" + view.entry().id())).body(toDto(view));
	}

	private static JournalEntryDto toDto(EntryView view) {
		JournalEntry entry = view.entry();
		var dto = new JournalEntryDto(entry.id(), entry.number(), entry.date(),
				JournalEntryKindDto.fromValue(entry.kind().code()), entry.description(), Documents.money(entry.total()),
				entry.amounts()
					.stream()
					.map(amount -> new JournalEntryLineDto(
							AccountsController.ref(view.chart().get(amount.accountId())),
							Documents.money(amount.debit()), Documents.money(amount.credit())))
					.toList(),
				entry.createdAt().atOffset(ZoneOffset.UTC));
		dto.setSource(entry.source()
			.map(source -> new JournalSourceDto(JournalSourceKindDto.fromValue(source.kind().code()), source.id()))
			.orElse(null));
		dto.setReverses(ref(view.reverses()));
		dto.setReversedBy(ref(view.reversedBy()));
		return dto;
	}

	private static DocumentRefDto ref(JournalEntry entry) {
		return entry == null ? null : Documents.ref(entry.id(), entry.number());
	}

}
