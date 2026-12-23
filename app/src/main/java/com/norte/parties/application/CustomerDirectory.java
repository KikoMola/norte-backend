package com.norte.parties.application;

import java.util.Optional;
import java.util.UUID;

import com.norte.parties.Customers;
import com.norte.parties.domain.Company;
import com.norte.parties.domain.CompanyRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link Customers} sobre las empresas del tenant. */
@Service
class CustomerDirectory implements Customers {

	private final CompanyRepository companies;

	CustomerDirectory(CompanyRepository companies) {
		this.companies = companies;
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<Customer> find(UUID companyId) {
		return companies.findById(companyId).map(CustomerDirectory::toCustomer);
	}

	private static Customer toCustomer(Company company) {
		Company.Profile profile = company.profile();
		Company.Address address = profile.address();
		return new Customer(company.id(), company.name(), company.taxId().value(), profile.customer(), profile.supplier(), address.line1(),
				address.line2(), address.postalCode(), address.city(), address.province(), address.country(),
				profile.email(), company.paymentMethodId());
	}

}
