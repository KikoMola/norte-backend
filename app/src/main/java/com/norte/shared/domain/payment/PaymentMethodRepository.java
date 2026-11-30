package com.norte.shared.domain.payment;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Formas de pago; RLS filtra por tenant. */
public interface PaymentMethodRepository extends JpaRepository<PaymentMethod, UUID> {

	@Query("select m from PaymentMethod m order by lower(m.name), m.id")
	List<PaymentMethod> findAllOrdered();

	@Query("select count(m) > 0 from PaymentMethod m where lower(m.name) = lower(:name) and m.id <> :excludeId")
	boolean existsByNameIgnoreCaseExcept(String name, UUID excludeId);

	@Query("select m from PaymentMethod m where m.byDefault = true")
	Optional<PaymentMethod> findDefault();

}
