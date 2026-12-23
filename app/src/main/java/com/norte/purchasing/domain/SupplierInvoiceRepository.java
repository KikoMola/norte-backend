package com.norte.purchasing.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

/** Facturas de proveedor; RLS filtra por tenant. */
public interface SupplierInvoiceRepository
		extends JpaRepository<SupplierInvoice, UUID>, JpaSpecificationExecutor<SupplierInvoice> {

	List<SupplierInvoice> findByPurchaseOrderIdOrderByCreatedAtAsc(UUID purchaseOrderId);

	@Query("select i.id from SupplierInvoice i where i.status = 'registered' order by i.issueDate, i.number")
	List<UUID> findRegisteredIds();

	/** Si ese proveedor ya nos ha mandado esa factura; las anuladas no cuentan. */
	@Query("""
			select count(i) > 0 from SupplierInvoice i
			where i.partyId = :supplierId and upper(i.supplierNumber) = upper(:number) and i.status <> 'voided'
			  and i.id <> :excludedId""")
	boolean existsNumber(UUID supplierId, String number, UUID excludedId);

}
