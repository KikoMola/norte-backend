package com.norte.treasury.domain;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Movimientos bancarios; RLS filtra por tenant. */
public interface BankTransactionRepository
		extends JpaRepository<BankTransaction, UUID>, JpaSpecificationExecutor<BankTransaction> {

	@Query("select t.fingerprint from BankTransaction t where t.bankAccountId = :accountId and t.fingerprint in :candidates")
	Set<String> findKnown(UUID accountId, Collection<String> candidates);

	/** Si hay algún movimiento conciliado con esa remesa. */
	@Query("select count(t) > 0 from BankTransaction t join t.matches m where m.batchId = :batchId")
	boolean existsForBatch(UUID batchId);

	/** El movimiento que creó ese cobro o pago, si salió de una conciliación. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from BankTransaction t where t.id = :id")
	Optional<BankTransaction> findForUpdate(UUID id);

}
