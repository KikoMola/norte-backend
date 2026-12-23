package com.norte.accounting.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.norte.accounting.domain.Account;
import com.norte.accounting.domain.JournalEntry;
import com.norte.accounting.domain.JournalEntry.Kind;
import com.norte.accounting.domain.JournalEntry.Origin;
import com.norte.accounting.domain.JournalEntryLine.Amount;
import com.norte.accounting.domain.JournalEntryRepository;
import com.norte.shared.application.documents.DocumentLists;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.NotFoundException;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Asientos manuales y libro diario (pasos 5.2 y 5.3). */
@Service
public class JournalService {

	static final int MAX_LINES = 200;

	private final JournalEntryRepository entries;

	private final AccountService accounts;

	private final JournalWriter writer;

	JournalService(JournalEntryRepository entries, AccountService accounts, JournalWriter writer) {
		this.entries = entries;
		this.accounts = accounts;
		this.writer = writer;
	}

	@Transactional(readOnly = true)
	public Window<JournalEntry> list(Filter filter, String query, LocalDate from, LocalDate to, int limit,
			ScrollPosition position) {
		Specification<JournalEntry> spec = filter.matching()
			.and(DocumentLists.containing(query, "number", "description"))
			.and((root, criteria, cb) -> from == null ? null
					: cb.greaterThanOrEqualTo(root.<LocalDate>get("issueDate"), from))
			.and((root, criteria, cb) -> to == null ? null
					: cb.lessThanOrEqualTo(root.<LocalDate>get("issueDate"), to));
		Window<JournalEntry> window = entries.findBy(spec,
				q -> q.sortBy(DocumentLists.ORDER).limit(limit).scroll(position));
		window.forEach(JournalEntry::amounts);
		return window;
	}

	/** Los asientos con lo que hace falta para enseñarlos: sus cuentas, a cuál anulan y cuál los anula. */
	@Transactional(readOnly = true)
	public List<EntryView> views(List<JournalEntry> list) {
		if (list.isEmpty()) {
			return List.of();
		}
		list.forEach(JournalEntry::amounts);
		Map<UUID, Account> chart = accounts.byId();
		Map<UUID, JournalEntry> reversals = entries.findReversalsOf(list.stream().map(JournalEntry::id).toList())
			.stream()
			.collect(Collectors.toMap(entry -> entry.reverses().orElseThrow(), Function.identity()));
		Map<UUID, JournalEntry> reversed = entries
			.findAllById(list.stream().flatMap(entry -> entry.reverses().stream()).toList())
			.stream()
			.collect(Collectors.toMap(JournalEntry::id, Function.identity()));
		return list.stream()
			.map(entry -> new EntryView(entry, chart, entry.reverses().map(reversed::get).orElse(null),
					reversals.get(entry.id())))
			.toList();
	}

	@Transactional(readOnly = true)
	public EntryView get(UUID id) {
		return views(List.of(find(id))).getFirst();
	}

	@Transactional
	public EntryView create(LocalDate date, String rawDescription, List<LineInput> lines) {
		Optional<LocalDate> lockedUntil = writer.lock();
		var check = new Violations();
		String description = check.required("description", rawDescription, JournalEntry.DESCRIPTION_MAX_LENGTH);
		if (date == null) {
			check.add("date", "required", "Este campo es obligatorio.");
		}
		else if (lockedUntil.isPresent() && !date.isAfter(lockedUntil.get())) {
			check.add("date", "journal_entry.date.locked", "Ese periodo está cerrado.");
		}
		List<Amount> amounts = amounts(lines == null ? List.of() : lines, check);
		check.throwIfAny();
		JournalEntry entry = writer.post(date, Kind.MANUAL, description, Origin.NONE, amounts);
		return get(entry.id());
	}

	private List<Amount> amounts(List<LineInput> lines, Violations check) {
		if (lines.size() < 2 || lines.size() > MAX_LINES) {
			check.add("lines", "journal_entry.lines.count", "Un asiento tiene de 2 a " + MAX_LINES + " apuntes.");
			return List.of();
		}
		Map<UUID, Account> chart = accounts.byId();
		int before = check.size();
		var amounts = new ArrayList<Amount>();
		for (int i = 0; i < lines.size(); i++) {
			LineInput line = lines.get(i);
			String field = "lines[" + i + "]";
			Account account = line.accountId() == null ? null : chart.get(line.accountId());
			if (account == null || account.isArchived()) {
				check.add(field + ".accountId", "journal_entry.account.invalid", "La cuenta no existe o está archivada.");
			}
			BigDecimal debit = Objects.requireNonNullElse(line.debit(), BigDecimal.ZERO);
			BigDecimal credit = Objects.requireNonNullElse(line.credit(), BigDecimal.ZERO);
			boolean oneSide = (debit.signum() > 0 && credit.signum() == 0)
					|| (credit.signum() > 0 && debit.signum() == 0);
			BigDecimal signed = debit.subtract(credit);
			if (!oneSide || signed.stripTrailingZeros().scale() > 2) {
				check.add(field + ".debit", "journal_entry.amount.invalid",
						"Un importe mayor que cero, en céntimos, al debe o al haber.");
			}
			else if (account != null) {
				amounts.add(new Amount(account.id(), Money.of(signed, Money.EUR)));
			}
		}
		if (check.size() == before && !JournalEntry.isBalanced(amounts)) {
			check.add("lines", "journal_entry.unbalanced", "El debe y el haber no suman lo mismo.");
		}
		return amounts;
	}

	/** Solo uno manual: los automáticos se corrigen en su factura. */
	@Transactional
	public EntryView reverse(UUID id) {
		writer.lock();
		JournalEntry entry = find(id);
		if (entry.kind() != Kind.MANUAL) {
			throw new ConflictException("journal_entry.not_manual", "Solo se anula un asiento manual");
		}
		if (entries.existsByReversesId(id)) {
			throw new ConflictException("journal_entry.reversed", "El asiento ya está anulado");
		}
		return get(writer.reverse(entry).id());
	}

	private JournalEntry find(UUID id) {
		return entries.findById(id)
			.orElseThrow(() -> new NotFoundException("journal_entry.not_found", "No existe el asiento"));
	}

	/** Qué asientos lista. */
	public enum Filter {

		ALL, MANUAL, AUTOMATIC;

		public static Optional<Filter> fromParameter(String parameter) {
			return Stream.of(values()).filter(value -> value.name().toLowerCase(Locale.ROOT).equals(parameter)).findFirst();
		}

		Specification<JournalEntry> matching() {
			return DocumentLists.with("kind", this == ALL ? null : name().toLowerCase(Locale.ROOT));
		}

	}

	/** Un apunte tal como llega, sin validar. */
	public record LineInput(UUID accountId, BigDecimal debit, BigDecimal credit) {
	}

	/** @param reverses a cuál anula, y {@code reversedBy} cuál lo anula; {@code null} si no hay */
	public record EntryView(JournalEntry entry, Map<UUID, Account> chart, JournalEntry reverses,
			JournalEntry reversedBy) {
	}

}
