package com.norte.parties.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Contactos; RLS filtra por tenant. */
public interface ContactRepository extends JpaRepository<Contact, UUID> {

	List<Contact> findByCompanyIdOrderByFirstNameAscLastNameAscIdAsc(UUID companyId);

	Optional<Contact> findByIdAndCompanyId(UUID id, UUID companyId);

	long countByCompanyId(UUID companyId);

	/** Por nombre completo o correo (paso 2.8); {@code like} ya en minúsculas y con comodines escapados. */
	@Query("""
			select c from Contact c
			where lower(concat(c.firstName, ' ', coalesce(c.lastName, ''))) like :like escape '\\'
			   or lower(coalesce(c.email, '')) like :like escape '\\'
			order by c.firstName, c.lastName, c.id""")
	List<Contact> search(String like, Limit limit);

}
