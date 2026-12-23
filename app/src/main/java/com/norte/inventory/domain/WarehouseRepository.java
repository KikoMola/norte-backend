package com.norte.inventory.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Almacenes; RLS filtra por tenant. */
public interface WarehouseRepository extends JpaRepository<Warehouse, UUID> {

	@Query("select w from Warehouse w order by w.byDefault desc, w.archived, lower(w.name), w.id")
	List<Warehouse> findAllOrdered();

	Optional<Warehouse> findByByDefaultTrue();

	@Query("select count(w) > 0 from Warehouse w where lower(w.name) = lower(:name) and w.id <> :excludeId")
	boolean existsByName(String name, UUID excludeId);

}
