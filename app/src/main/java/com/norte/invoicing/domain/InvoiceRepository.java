package com.norte.invoicing.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

/** Facturas; RLS filtra por tenant. */
public interface InvoiceRepository extends JpaRepository<Invoice, UUID>, JpaSpecificationExecutor<Invoice> {

	/** Emitidas con fecha desde {@code from}: las cifras del inicio (paso 1.21). */
	@Query("select i from Invoice i where i.status = 'issued' and i.issueDate >= :from")
	List<Invoice> findIssuedSince(LocalDate from);

	@Query("select i.id from Invoice i where i.status = 'issued' order by i.issueDate, i.fullNumber")
	List<UUID> findIssuedIds();

	/** Emitidas con algo por cobrar. */
	@Query("select i from Invoice i where i.status = 'issued' and i.paidTotal < i.total")
	List<Invoice> findIssuedWithOutstanding();

}
