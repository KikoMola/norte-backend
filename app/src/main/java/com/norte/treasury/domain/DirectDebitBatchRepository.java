package com.norte.treasury.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Remesas; RLS filtra por tenant. */
public interface DirectDebitBatchRepository
		extends JpaRepository<DirectDebitBatch, UUID>, JpaSpecificationExecutor<DirectDebitBatch> {

	/** Bloquea la remesa: no se cobra ni se devuelve dos veces. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select b from DirectDebitBatch b where b.id = :id")
	Optional<DirectDebitBatch> findForUpdate(UUID id);

	/** En qué remesa sin cobrar está cada vencimiento. */
	@Query("""
			select i.dueItemId as dueItemId, b.id as batchId, b.number as number
			from DirectDebitBatch b join b.items i where b.status = 'open'""")
	List<Reserved> reserved();

	@Query("select b from DirectDebitBatch b where b.status = 'open' order by b.chargeDate, b.id")
	List<DirectDebitBatch> findOpen();

	interface Reserved {

		UUID getDueItemId();

		UUID getBatchId();

		String getNumber();

	}

}
