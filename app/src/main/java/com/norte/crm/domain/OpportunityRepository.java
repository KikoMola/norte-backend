package com.norte.crm.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Oportunidades; RLS filtra por tenant. */
public interface OpportunityRepository extends JpaRepository<Opportunity, UUID>, JpaSpecificationExecutor<Opportunity> {

	/** Abiertas por etapa: cuántas, su importe y la suma de importe × probabilidad (sin dividir entre 100). */
	@Query("""
			select o.stageId as stageId, count(o) as count, coalesce(sum(o.amount), 0) as amount,
			       coalesce(sum(o.amount * o.probability), 0) as weighted
			from Opportunity o
			where o.status = 'open' and (:ownerId is null or o.ownerId = :ownerId)
			group by o.stageId""")
	List<StageFigures> openByStage(String ownerId);

	/** Cerradas con ese estado en el intervalo [from, to). */
	@Query("""
			select count(o) as count, coalesce(sum(o.amount), 0) as amount
			from Opportunity o
			where o.status = :status and o.closedAt >= :from and o.closedAt < :to
			  and (:ownerId is null or o.ownerId = :ownerId)""")
	ClosedFigures closedBetween(String status, Instant from, Instant to, String ownerId);

	/** Por título (paso 2.8), primero las abiertas; {@code like} ya en minúsculas y con comodines escapados. */
	@Query("""
			select o from Opportunity o where lower(o.title) like :like escape '\\'
			order by case when o.status = 'open' then 0 else 1 end, o.expectedCloseDate, o.id""")
	List<Opportunity> search(String like, Limit limit);

	@Query("select count(o) from Opportunity o where o.stageId = :stageId and o.status = 'open'")
	long countOpenInStage(UUID stageId);

	/** Lleva las cerradas de una etapa que se borra a otra; no pasa por Envers: es un ajuste técnico. */
	@Modifying(flushAutomatically = true)
	@Query("update Opportunity o set o.stageId = :to where o.stageId = :from and o.status <> 'open'")
	int moveClosed(UUID from, UUID to);

	interface StageFigures {

		UUID getStageId();

		long getCount();

		BigDecimal getAmount();

		BigDecimal getWeighted();

	}

	interface ClosedFigures {

		long getCount();

		BigDecimal getAmount();

	}

}
