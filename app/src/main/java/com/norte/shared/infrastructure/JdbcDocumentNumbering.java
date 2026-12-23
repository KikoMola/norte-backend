package com.norte.shared.infrastructure;

import java.time.LocalDate;

import com.norte.shared.application.TenantContext;
import com.norte.shared.application.documents.DocumentNumbering;
import com.norte.shared.application.settings.CompanySettingsService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Contador con {@code ON CONFLICT DO UPDATE}, como el de las facturas (ADR 0010). */
@Component
class JdbcDocumentNumbering implements DocumentNumbering {

	private static final String NEXT = """
			insert into shared.document_counter (tenant_id, prefix, fiscal_year, last_number)
			values (:tenant, :prefix, :year, 1)
			on conflict (tenant_id, prefix, fiscal_year)
			do update set last_number = shared.document_counter.last_number + 1
			returning last_number""";

	private final JdbcClient jdbc;

	private final CompanySettingsService settings;

	JdbcDocumentNumbering(JdbcClient jdbc, CompanySettingsService settings) {
		this.jdbc = jdbc;
		this.settings = settings;
	}

	@Override
	public String next(Prefix prefix, LocalDate date) {
		int year = settings.current().fiscalYearOf(date);
		int number = jdbc.sql(NEXT)
			.param("tenant", TenantContext.requireTenantId())
			.param("prefix", prefix.name())
			.param("year", year)
			.query(Integer.class)
			.single();
		return "%s%d-%05d".formatted(prefix, year, number);
	}

}
