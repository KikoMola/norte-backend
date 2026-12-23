package com.norte.sales.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/** Albaranes; RLS filtra por tenant. */
public interface DeliveryNoteRepository
		extends JpaRepository<DeliveryNote, UUID>, JpaSpecificationExecutor<DeliveryNote> {

	List<DeliveryNote> findByOrderIdOrderByCreatedAtDesc(UUID orderId);

}
