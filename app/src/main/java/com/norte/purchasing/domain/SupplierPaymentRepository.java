package com.norte.purchasing.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Pagos a proveedores; RLS filtra por tenant. */
public interface SupplierPaymentRepository extends JpaRepository<SupplierPayment, UUID> {

	List<SupplierPayment> findByInvoiceIdOrderByPaidOnAscCreatedAtAsc(UUID invoiceId);

	Optional<SupplierPayment> findByIdAndInvoiceId(UUID id, UUID invoiceId);

}
