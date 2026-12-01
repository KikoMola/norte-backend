package com.norte.invoicing.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Registro de eventos de las facturas; RLS filtra por tenant. */
public interface InvoiceEventRepository extends JpaRepository<InvoiceEvent, UUID> {

	@Query("select e from InvoiceEvent e where e.invoiceId = :invoiceId order by e.occurredAt, e.id")
	List<InvoiceEvent> findByInvoice(UUID invoiceId);

}
