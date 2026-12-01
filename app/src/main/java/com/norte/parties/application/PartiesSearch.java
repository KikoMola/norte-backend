package com.norte.parties.application;

import java.util.List;
import java.util.stream.Stream;

import com.norte.parties.domain.Company;
import com.norte.parties.domain.CompanyRepository;
import com.norte.parties.domain.ContactRepository;
import com.norte.shared.application.search.SearchProvider;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.access.TenantAccess;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

/** Empresas (por nombre o NIF) y contactos (por nombre o correo) en la paleta de comandos (paso 2.8). */
@Component
class PartiesSearch implements SearchProvider {

	private final CompanyRepository companies;

	private final ContactRepository contacts;

	PartiesSearch(CompanyRepository companies, ContactRepository contacts) {
		this.companies = companies;
		this.contacts = contacts;
	}

	@Override
	public int order() {
		return 10;
	}

	@Override
	public boolean available(TenantAccess access) {
		return access.can(Permission.COMPANY_READ);
	}

	@Override
	public List<Hit> search(String query, int limit) {
		Stream<Hit> companyHits = companies
			.findBy(CompanyService.matching(query.strip()), q -> q.sortBy(Sort.by("name", "id")).limit(limit).all())
			.stream()
			.map(PartiesSearch::hit);
		Stream<Hit> contactHits = contacts.search(SearchProvider.like(query), Limit.of(limit))
			.stream()
			.map(contact -> new Hit("contact", contact.id(), contact.fullName(),
					contact.details().email() == null ? null : contact.details().email(), contact.companyId()));
		return Stream.concat(companyHits, contactHits).toList();
	}

	private static Hit hit(Company company) {
		return new Hit("company", company.id(), company.name(), company.taxId().value(), null);
	}

}
