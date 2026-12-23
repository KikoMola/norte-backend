package com.norte.catalog.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

/** Productos y servicios; RLS filtra por tenant. */
public interface ProductRepository extends JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {

	boolean existsByReference(String reference);

	boolean existsByReferenceAndIdNot(String reference, UUID id);

	/** Productos físicos sin archivar; {@code like} ya lleva sus comodines y va en minúsculas. */
	@Query("""
			select p from Product p
			where p.kind = 'product' and p.archived = false
			  and (lower(p.name) like :like escape '\\' or lower(p.reference) like :like escape '\\')
			order by p.name, p.id""")
	List<Product> searchStocked(String like, Limit limit);

}
