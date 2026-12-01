package com.norte.parties.application;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.norte.parties.Companies;
import com.norte.parties.domain.Company;
import com.norte.parties.domain.CompanyRepository;
import com.norte.parties.domain.Contact;
import com.norte.parties.domain.ContactRepository;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link Companies} sobre las empresas y contactos del tenant (RLS). */
@Service
class CompanyDirectory implements Companies {

	private final CompanyRepository companies;

	private final ContactRepository contacts;

	CompanyDirectory(CompanyRepository companies, ContactRepository contacts) {
		this.companies = companies;
		this.contacts = contacts;
	}

	@Override
	@Transactional(readOnly = true)
	public boolean exists(UUID companyId) {
		return companies.existsById(companyId);
	}

	@Override
	@Transactional(readOnly = true)
	public boolean hasContact(UUID companyId, UUID contactId) {
		return contacts.findByIdAndCompanyId(contactId, companyId).isPresent();
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, String> names(Collection<UUID> companyIds) {
		return companies.findAllById(companyIds).stream().collect(Collectors.toMap(Company::id, Company::name));
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, String> contactNames(Collection<UUID> contactIds) {
		return contacts.findAllById(contactIds).stream().collect(Collectors.toMap(Contact::id, Contact::fullName));
	}

	@Override
	@Transactional(readOnly = true)
	public List<UUID> idsMatching(String query, int limit) {
		return companies
			.findBy(CompanyService.matching(query.strip()),
					q -> q.sortBy(Sort.by("name", "id")).limit(limit).all())
			.stream()
			.map(Company::id)
			.toList();
	}

}
