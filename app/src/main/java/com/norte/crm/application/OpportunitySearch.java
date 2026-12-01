package com.norte.crm.application;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import com.norte.crm.domain.Opportunity;
import com.norte.crm.domain.OpportunityRepository;
import com.norte.parties.Companies;
import com.norte.shared.application.search.SearchProvider;
import com.norte.shared.domain.access.BusinessModule;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.access.TenantAccess;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

/** Oportunidades por título en la paleta de comandos (paso 2.8), con su empresa como detalle. */
@Component
class OpportunitySearch implements SearchProvider {

	private final OpportunityRepository opportunities;

	private final Companies companies;

	OpportunitySearch(OpportunityRepository opportunities, Companies companies) {
		this.opportunities = opportunities;
		this.companies = companies;
	}

	@Override
	public int order() {
		return 30;
	}

	@Override
	public boolean available(TenantAccess access) {
		return access.hasModule(BusinessModule.CRM) && access.can(Permission.OPPORTUNITY_READ);
	}

	@Override
	public List<Hit> search(String query, int limit) {
		List<Opportunity> found = opportunities.search(SearchProvider.like(query), Limit.of(limit));
		var names = companies.names(found.stream().map(Opportunity::companyId).collect(Collectors.toSet()));
		return found.stream()
			.map(opportunity -> new Hit("opportunity", opportunity.id(), opportunity.title(),
					names.get(opportunity.companyId()), (UUID) null))
			.toList();
	}

}
