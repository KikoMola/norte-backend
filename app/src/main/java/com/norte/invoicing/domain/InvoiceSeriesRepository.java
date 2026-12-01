package com.norte.invoicing.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Series de facturación; RLS filtra por tenant. */
public interface InvoiceSeriesRepository extends JpaRepository<InvoiceSeries, UUID> {

	@Query("select s from InvoiceSeries s order by s.rectifying, s.code")
	List<InvoiceSeries> findAllOrdered();

	@Query("select s from InvoiceSeries s where s.byDefault = true and s.rectifying = false")
	Optional<InvoiceSeries> findDefault();

}
