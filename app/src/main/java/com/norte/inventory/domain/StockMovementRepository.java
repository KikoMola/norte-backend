package com.norte.inventory.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/** Movimientos de almacén; RLS filtra por tenant. */
public interface StockMovementRepository
		extends JpaRepository<StockMovement, UUID>, JpaSpecificationExecutor<StockMovement> {

	List<StockMovement> findByDocumentId(UUID documentId);

}
