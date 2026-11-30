package com.norte.shared.domain.payment;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Vencimientos de las formas de pago; RLS filtra por tenant. */
public interface PaymentInstallmentRepository extends JpaRepository<PaymentInstallment, UUID> {

	List<PaymentInstallment> findByPaymentMethodIdInOrderByPosition(Collection<UUID> paymentMethodIds);

	List<PaymentInstallment> findByPaymentMethodIdOrderByPosition(UUID paymentMethodId);

}
