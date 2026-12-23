package com.norte.catalog.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Tarifas; RLS filtra por tenant. */
public interface PriceListRepository extends JpaRepository<PriceList, UUID> {

	@Query("""
			select l.id as id, l.name as name, l.discount as discount,
			  (select count(r) from PriceList o join o.rules r where o.id = l.id) as ruleCount,
			  (select count(c) from PriceListCustomer c where c.priceListId = l.id) as customerCount
			from PriceList l order by lower(l.name), l.id""")
	List<Summary> summaries();

	@Query("select count(l) > 0 from PriceList l where lower(l.name) = lower(:name) and l.id <> :excludedId")
	boolean existsByName(String name, UUID excludedId);

	interface Summary {

		UUID getId();

		String getName();

		BigDecimal getDiscount();

		long getRuleCount();

		long getCustomerCount();

	}

}
