package com.norte.catalog.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Familias; RLS filtra por tenant. */
public interface ProductFamilyRepository extends JpaRepository<ProductFamily, UUID> {

	@Query("select f from ProductFamily f order by lower(f.name), f.id")
	List<ProductFamily> findAllOrdered();

	@Query("select p.familyId as id, count(p) as count from Product p where p.familyId is not null group by p.familyId")
	List<FamilyCount> productCounts();

	@Query("select count(r) from PriceListRule r where r.familyId = :familyId")
	long ruleCount(UUID familyId);

	interface FamilyCount {

		UUID getId();

		long getCount();

	}

}
