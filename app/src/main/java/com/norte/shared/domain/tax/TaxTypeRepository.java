package com.norte.shared.domain.tax;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Tipos impositivos; RLS filtra por tenant. */
public interface TaxTypeRepository extends JpaRepository<TaxType, UUID> {

	/** Primero los de IVA y luego las retenciones; dentro de cada clase, por nombre. */
	@Query("select t from TaxType t order by case when t.kind = 'vat' then 0 else 1 end, lower(t.name), t.id")
	List<TaxType> findAllOrdered();

	@Query("select count(t) > 0 from TaxType t where lower(t.name) = lower(:name) and t.id <> :excludeId")
	boolean existsByNameIgnoreCaseExcept(String name, UUID excludeId);

	@Query("select t from TaxType t where t.kind = :kind and t.byDefault = true")
	Optional<TaxType> findDefault(String kind);

}
