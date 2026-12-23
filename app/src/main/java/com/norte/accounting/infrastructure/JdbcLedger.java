package com.norte.accounting.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.norte.accounting.application.Ledger;
import com.norte.accounting.application.Ledger.AccountSums;
import com.norte.accounting.application.Ledger.Row;
import com.norte.accounting.application.Ledger.YearFigures;
import com.norte.shared.application.TenantContext;
import com.norte.shared.domain.Money;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class JdbcLedger implements Ledger {

	private static final String FORMAL = "('regularization', 'closing', 'opening')";

	private static final String SUMS = """
			with line as (
			  select case when e.issue_date < :yearStart and left(a.code, 1) in ('6', '7') then '129' else a.code end as code,
			    e.issue_date as day, l.debit, l.credit
			  from accounting.journal_entry e
			  join accounting.journal_entry_line l on l.tenant_id = e.tenant_id and l.entry_id = e.id
			  join accounting.account a on a.tenant_id = l.tenant_id and a.id = l.account_id
			  where e.issue_date <= :to and e.kind not in %s)
			select code,
			  coalesce(sum(debit - credit) filter (where day < :from), 0) as opening,
			  coalesce(sum(debit) filter (where day >= :from), 0) as debit,
			  coalesce(sum(credit) filter (where day >= :from), 0) as credit
			from line group by code order by code""".formatted(FORMAL);

	private static final String ROWS = """
			select e.id, e.number, e.issue_date, e.description, l.debit, l.credit
			from accounting.journal_entry e
			join accounting.journal_entry_line l on l.tenant_id = e.tenant_id and l.entry_id = e.id
			where l.account_id = :account and e.issue_date between :from and :to and e.kind not in %s
			order by e.issue_date, e.created_at, e.id, l.position""".formatted(FORMAL);

	private static final String YEARS = """
			select e.fiscal_year, count(distinct e.id) as entries,
			  coalesce(sum(l.credit - l.debit) filter (where left(a.code, 1) in ('6', '7') and e.kind not in %s), 0) as result
			from accounting.journal_entry e
			join accounting.journal_entry_line l on l.tenant_id = e.tenant_id and l.entry_id = e.id
			join accounting.account a on a.tenant_id = l.tenant_id and a.id = l.account_id
			group by e.fiscal_year order by e.fiscal_year""".formatted(FORMAL);

	private final JdbcClient jdbc;

	JdbcLedger(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public List<AccountSums> sums(LocalDate yearStart, LocalDate from, LocalDate to) {
		return jdbc.sql(SUMS)
			.param("yearStart", yearStart)
			.param("from", from)
			.param("to", to)
			.query((row, index) -> new AccountSums(row.getString("code"), money(row, "opening"), money(row, "debit"),
					money(row, "credit")))
			.list();
	}

	@Override
	public List<Row> rows(UUID accountId, LocalDate from, LocalDate to) {
		return jdbc.sql(ROWS)
			.param("account", accountId)
			.param("from", from)
			.param("to", to)
			.query((row, index) -> new Row(row.getObject("id", UUID.class), row.getString("number"),
					row.getObject("issue_date", LocalDate.class), row.getString("description"), money(row, "debit"),
					money(row, "credit")))
			.list();
	}

	@Override
	public List<YearFigures> years() {
		return jdbc.sql(YEARS)
			.query((row, index) -> new YearFigures(row.getInt("fiscal_year"), row.getInt("entries"),
					money(row, "result")))
			.list();
	}

	@Override
	public Optional<LocalDate> lock() {
		jdbc.sql("insert into accounting.ledger_lock (tenant_id) values (:tenant) on conflict do nothing")
			.param("tenant", TenantContext.requireTenantId())
			.update();
		return read("select locked_until from accounting.ledger_lock for update");
	}

	@Override
	public Optional<LocalDate> lockedUntil() {
		return read("select locked_until from accounting.ledger_lock");
	}

	private Optional<LocalDate> read(String sql) {
		return jdbc.sql(sql)
			.query((row, index) -> Optional.ofNullable(row.getObject("locked_until", LocalDate.class)))
			.optional()
			.flatMap(found -> found);
	}

	@Override
	public void lockUntil(LocalDate date) {
		jdbc.sql("update accounting.ledger_lock set locked_until = cast(:date as date)").param("date", date).update();
	}

	@Override
	public Set<Integer> closedYears() {
		return Set.copyOf(jdbc.sql("select fiscal_year from accounting.fiscal_year_close").query(Integer.class).list());
	}

	@Override
	public void markClosed(int fiscalYear, Instant now) {
		jdbc.sql("insert into accounting.fiscal_year_close (tenant_id, fiscal_year, closed_at) values (:tenant, :year, :now)")
			.param("tenant", TenantContext.requireTenantId())
			.param("year", fiscalYear)
			.param("now", now.atOffset(ZoneOffset.UTC))
			.update();
	}

	private static Money money(ResultSet row, String column) throws SQLException {
		return Money.of(row.getBigDecimal(column), Money.EUR);
	}

}
