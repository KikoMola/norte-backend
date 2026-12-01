package com.norte.invoicing.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Cobros de las facturas; RLS filtra por tenant. */
public interface InvoicePaymentRepository extends JpaRepository<InvoicePayment, UUID> {

	List<InvoicePayment> findByInvoiceIdOrderByPaidOnAscIdAsc(UUID invoiceId);

	Optional<InvoicePayment> findByIdAndInvoiceId(UUID id, UUID invoiceId);

}
