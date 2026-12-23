package com.norte.sales.application;

import java.util.List;

import com.norte.shared.application.search.SearchProvider;
import com.norte.shared.application.search.SearchProvider.Hit;
import com.norte.shared.domain.access.BusinessModule;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.access.TenantAccess;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.stereotype.Component;

/** Presupuestos por número o cliente en la paleta de comandos (paso 3.3). */
@Component
class QuoteSearch implements SearchProvider {

	private final QuoteService quotes;

	QuoteSearch(QuoteService quotes) {
		this.quotes = quotes;
	}

	@Override
	public int order() {
		return 32;
	}

	@Override
	public boolean available(TenantAccess access) {
		return access.hasModule(BusinessModule.SALES) && access.can(Permission.QUOTE_READ);
	}

	@Override
	public List<Hit> search(String query, int limit) {
		return quotes.list(QuoteService.Filter.ALL, query, null, limit, ScrollPosition.keyset())
			.stream()
			.map(quote -> new Hit("quote", quote.id(), quote.number(), quote.partyName(), null))
			.toList();
	}

}
