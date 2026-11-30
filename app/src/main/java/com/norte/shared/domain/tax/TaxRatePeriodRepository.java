package com.norte.shared.domain.tax;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Tramos de vigencia de los tipos impositivos; RLS filtra por tenant. */
public interface TaxRatePeriodRepository extends JpaRepository<TaxRatePeriod, UUID> {

	List<TaxRatePeriod> findByTaxTypeIdIn(Collection<UUID> taxTypeIds);

	List<TaxRatePeriod> findByTaxTypeId(UUID taxTypeId);

}
