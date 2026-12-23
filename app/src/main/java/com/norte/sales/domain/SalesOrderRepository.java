package com.norte.sales.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Pedidos de venta; RLS filtra por tenant. */
public interface SalesOrderRepository extends JpaRepository<SalesOrder, UUID>, JpaSpecificationExecutor<SalesOrder> {

	/** Bloquea el pedido: dos entregas a la vez no pueden sacar más de lo pedido. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select o from SalesOrder o where o.id = :id")
	Optional<SalesOrder> findForUpdate(UUID id);

	Optional<SalesOrder> findByQuoteId(UUID quoteId);

	@Query("""
			select l.productId as productId, sum(l.quantity - l.delivered) as quantity
			from SalesOrder o join o.lines l
			where o.cancelled = false and l.needsDelivery = true and l.quantity > l.delivered and l.productId is not null
			group by l.productId""")
	List<Pending> pendingByProduct();

	interface Pending {

		UUID getProductId();

		BigDecimal getQuantity();

	}

}
