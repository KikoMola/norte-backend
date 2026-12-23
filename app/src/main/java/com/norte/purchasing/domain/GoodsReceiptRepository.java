package com.norte.purchasing.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/** Recepciones; RLS filtra por tenant. */
public interface GoodsReceiptRepository
		extends JpaRepository<GoodsReceipt, UUID>, JpaSpecificationExecutor<GoodsReceipt> {

	List<GoodsReceipt> findByOrderIdOrderByCreatedAtDesc(UUID orderId);

}
