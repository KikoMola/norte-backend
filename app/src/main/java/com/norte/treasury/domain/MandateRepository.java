package com.norte.treasury.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Mandatos; RLS filtra por tenant. */
public interface MandateRepository extends JpaRepository<Mandate, UUID> {

	List<Mandate> findByActiveTrue();

	Optional<Mandate> findByCompanyIdAndActiveTrue(UUID companyId);

	boolean existsByReference(String reference);

}
