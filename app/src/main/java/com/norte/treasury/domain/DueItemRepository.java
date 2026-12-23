package com.norte.treasury.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

/** Vencimientos; RLS filtra por tenant. Se escriben con SQL en {@code DueItemSync}. */
public interface DueItemRepository extends JpaRepository<DueItem, UUID>, JpaSpecificationExecutor<DueItem> {

	/** Los que tienen algo pendiente y vencen hasta {@code to}. */
	@Query("select d from DueItem d where d.settled < d.amount and d.dueDate <= :to order by d.dueDate, d.id")
	List<DueItem> findOpenUntil(LocalDate to);

	@Query("select d from DueItem d where d.settled < d.amount and d.direction = :direction order by d.dueDate, d.id")
	List<DueItem> findOpen(String direction);

}
