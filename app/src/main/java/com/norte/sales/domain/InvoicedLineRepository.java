package com.norte.sales.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Qué ha facturado cada pedido; RLS filtra por tenant. */
public interface InvoicedLineRepository extends JpaRepository<InvoicedLine, UUID> {

	List<InvoicedLine> findByOrderId(UUID orderId);

	List<InvoicedLine> findByInvoiceId(UUID invoiceId);

}
