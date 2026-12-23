package com.norte.purchasing.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Pedidos de compra; RLS filtra por tenant. */
public interface PurchaseOrderRepository
		extends JpaRepository<PurchaseOrder, UUID>, JpaSpecificationExecutor<PurchaseOrder> {

	/** Bloquea el pedido: dos recepciones a la vez no pueden pasar de lo pedido. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select o from PurchaseOrder o where o.id = :id")
	Optional<PurchaseOrder> findForUpdate(UUID id);

	@Query("""
			select l.productId as productId, sum(l.quantity - l.received) as quantity
			from PurchaseOrder o join o.lines l
			where o.state = 'sent' and l.needsReceipt = true and l.quantity > l.received and l.productId is not null
			group by l.productId""")
	List<Pending> pendingByProduct();

	interface Pending {

		UUID getProductId();

		BigDecimal getQuantity();

	}

}
