package com.norte.crm.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Etapas del embudo; RLS filtra por tenant. */
public interface OpportunityStageRepository extends JpaRepository<OpportunityStage, UUID> {

	List<OpportunityStage> findAllByOrderByPositionAsc();

}
