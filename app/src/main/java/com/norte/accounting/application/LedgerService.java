package com.norte.accounting.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.norte.accounting.application.Ledger.AccountSums;
import com.norte.accounting.application.Ledger.Row;
import com.norte.accounting.application.Ledger.YearFigures;
import com.norte.accounting.domain.Account;
import com.norte.accounting.domain.Account.Nature;
import com.norte.accounting.domain.ChartOfAccounts;
import com.norte.accounting.domain.JournalEntry.Kind;
import com.norte.accounting.domain.JournalEntry.Origin;
import com.norte.accounting.domain.JournalEntryLine;
import com.norte.accounting.domain.JournalEntryLine.Amount;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.ValidationException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Libro mayor, balance y cierres (pasos 5.3 y 5.4). */
@Service
public class LedgerService {

	private final Ledger ledger;

	private final AccountService accounts;

	private final JournalWriter writer;

	private final CompanySettingsService settings;

	private final Clock clock;

	LedgerService(Ledger ledger, AccountService accounts, JournalWriter writer, CompanySettingsService settings,
			Clock clock) {
		this.ledger = ledger;
		this.accounts = accounts;
		this.writer = writer;
		this.settings = settings;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public AccountLedger account(UUID accountId, LocalDate from, LocalDate to) {
		Account account = accounts.get(accountId);
		Range range = range(from, to);
		AccountSums sums = ledger.sums(yearStart(range.from()), range.from(), range.to())
			.stream()
			.filter(found -> found.code().equals(account.code()))
			.findFirst()
			.orElse(new AccountSums(account.code(), zero(), zero(), zero()));
		return new AccountLedger(account, range, sums, ledger.rows(accountId, range.from(), range.to()));
	}

	@Transactional(readOnly = true)
	public TrialBalance trialBalance(LocalDate from, LocalDate to) {
		Range range = range(from, to);
		Map<String, Account> chart = chart();
		List<BalanceRow> rows = ledger.sums(yearStart(range.from()), range.from(), range.to())
			.stream()
			.filter(sums -> !(sums.opening().isZero() && sums.debit().isZero() && sums.credit().isZero()))
			.map(sums -> new BalanceRow(chart.get(sums.code()), sums))
			.toList();
		return new TrialBalance(range, rows);
	}

	/** Desde el primero con asientos hasta el actual, el más reciente primero. */
	@Transactional(readOnly = true)
	public FiscalYears fiscalYears() {
		Map<Integer, YearFigures> figures = ledger.years()
			.stream()
			.collect(Collectors.toMap(YearFigures::year, Function.identity()));
		Set<Integer> closed = ledger.closedYears();
		int current = settings.current().fiscalYearOf(settings.today());
		int first = figures.keySet().stream().mapToInt(Integer::intValue).min().orElse(current);
		int last = Math.max(current, figures.keySet().stream().mapToInt(Integer::intValue).max().orElse(current));
		List<FiscalYear> years = IntStream.rangeClosed(first, last)
			.map(offset -> last - (offset - first))
			.mapToObj(year -> {
				YearFigures found = figures.getOrDefault(year, new YearFigures(year, 0, zero()));
				return new FiscalYear(year, start(year), start(year + 1).minusDays(1), closed.contains(year),
						found.result(), found.entries());
			})
			.toList();
		return new FiscalYears(ledger.lockedUntil().orElse(null), years);
	}

	/** Cierra hasta esa fecha o, con {@code null} o una anterior, reabre. Un ejercicio cerrado no se reabre. */
	@Transactional
	public FiscalYears lockUntil(LocalDate date) {
		ledger.lock();
		if (date != null && (!date.equals(date.with(TemporalAdjusters.lastDayOfMonth()))
				|| !date.isBefore(settings.today()))) {
			throw ValidationException.of("lockedUntil", "accounting_lock.invalid", "Tiene que ser fin de un mes ya pasado.");
		}
		Optional<LocalDate> closed = lastClosedDay();
		if (closed.isPresent() && (date == null || date.isBefore(closed.get()))) {
			throw ValidationException.of("lockedUntil", "accounting_lock.year_closed",
					"Un ejercicio cerrado no se puede reabrir.");
		}
		ledger.lockUntil(date);
		return fiscalYears();
	}

	/**
	 * Regularización (gastos e ingresos contra la 129), cierre (todas las cuentas a cero) y apertura del siguiente. Los
	 * tres son del propio cierre y se escriben aunque sus meses estén cerrados.
	 */
	@Transactional
	public FiscalYears closeYear(int year) {
		Optional<LocalDate> lockedUntil = ledger.lock();
		FiscalYears current = fiscalYears();
		FiscalYear closing = current.years()
			.stream()
			.filter(candidate -> candidate.year() == year)
			.findFirst()
			.orElseThrow(() -> new NotFoundException("fiscal_year.not_found", "No hay asientos en ese ejercicio"));
		if (closing.closed()) {
			throw new ConflictException("fiscal_year.closed", "El ejercicio ya está cerrado");
		}
		if (!closing.to().isBefore(settings.today())) {
			throw new ConflictException("fiscal_year.not_finished", "El ejercicio no ha terminado");
		}
		if (current.years().stream().anyMatch(candidate -> candidate.year() < year && !candidate.closed())) {
			throw new ConflictException("fiscal_year.previous_open", "Antes hay que cerrar el ejercicio anterior");
		}

		Map<String, Account> chart = chart();
		var balances = new TreeMap<String, Money>();
		ledger.sums(closing.from(), closing.from(), closing.to())
			.forEach(sums -> balances.put(sums.code(), sums.balance()));

		var regularization = new ArrayList<Amount>();
		Money result = zero();
		for (Map.Entry<String, Money> entry : balances.entrySet()) {
			if (Nature.of(entry.getKey()) != Nature.BALANCE && !entry.getValue().isZero()) {
				regularization.add(new Amount(chart.get(entry.getKey()).id(), entry.getValue().negate()));
				result = result.plus(entry.getValue());
			}
		}
		if (!result.isZero()) {
			regularization.add(new Amount(chart.get(ChartOfAccounts.PROFIT).id(), result));
		}
		balances.keySet().removeIf(code -> Nature.of(code) != Nature.BALANCE);
		balances.merge(ChartOfAccounts.PROFIT, result, Money::plus);
		List<Amount> closed = balances.entrySet()
			.stream()
			.filter(entry -> !entry.getValue().isZero())
			.map(entry -> new Amount(chart.get(entry.getKey()).id(), entry.getValue().negate()))
			.toList();

		if (!regularization.isEmpty()) {
			writer.write(closing.to(), Kind.REGULARIZATION, "Regularización del ejercicio " + year, Origin.NONE,
					regularization);
		}
		if (!closed.isEmpty()) {
			writer.write(closing.to(), Kind.CLOSING, "Cierre del ejercicio " + year, Origin.NONE, closed);
			writer.write(closing.to().plusDays(1), Kind.OPENING, "Apertura del ejercicio " + (year + 1), Origin.NONE,
					JournalEntryLine.opposite(closed));
		}
		ledger.markClosed(year, clock.instant());
		if (lockedUntil.isEmpty() || lockedUntil.get().isBefore(closing.to())) {
			ledger.lockUntil(closing.to());
		}
		return fiscalYears();
	}

	private Optional<LocalDate> lastClosedDay() {
		return ledger.closedYears().stream().max(Integer::compare).map(year -> start(year + 1).minusDays(1));
	}

	private Map<String, Account> chart() {
		return accounts.list().stream().collect(Collectors.toMap(Account::code, Function.identity()));
	}

	/** Por defecto, el ejercicio entero. Como mucho un año. */
	private Range range(LocalDate from, LocalDate to) {
		LocalDate start = from == null ? yearStart(to == null ? settings.today() : to) : from;
		LocalDate end = to == null ? start(settings.current().fiscalYearOf(start) + 1).minusDays(1) : to;
		if (end.isBefore(start) || end.isAfter(start.plusYears(1))) {
			throw ValidationException.of("to", "period.invalid",
					"Las fechas tienen que ir en orden y abarcar como mucho un año.");
		}
		return new Range(start, end);
	}

	private LocalDate yearStart(LocalDate date) {
		return start(settings.current().fiscalYearOf(date));
	}

	private LocalDate start(int year) {
		return settings.current().fiscalYearStart(year);
	}

	private static Money zero() {
		return Money.zero(Money.EUR);
	}

	public record Range(LocalDate from, LocalDate to) {
	}

	public record AccountLedger(Account account, Range range, AccountSums sums, List<Row> rows) {
	}

	public record BalanceRow(Account account, AccountSums sums) {
	}

	public record TrialBalance(Range range, List<BalanceRow> rows) {

		public Money debit() {
			return sum(row -> true, sums -> sums.debit());
		}

		public Money credit() {
			return sum(row -> true, sums -> sums.credit());
		}

		public Money income() {
			return sum(row -> row.account().nature() == Nature.INCOME, sums -> sums.credit().minus(sums.debit()));
		}

		public Money expenses() {
			return sum(row -> row.account().nature() == Nature.EXPENSE, sums -> sums.debit().minus(sums.credit()));
		}

		private Money sum(Predicate<BalanceRow> which, Function<AccountSums, Money> what) {
			return rows.stream().filter(which).map(row -> what.apply(row.sums())).reduce(zero(), Money::plus);
		}

	}

	public record FiscalYear(int year, LocalDate from, LocalDate to, boolean closed, Money result, int entries) {
	}

	/** @param lockedUntil hasta qué día no se admiten asientos, o {@code null} */
	public record FiscalYears(LocalDate lockedUntil, List<FiscalYear> years) {
	}

}
