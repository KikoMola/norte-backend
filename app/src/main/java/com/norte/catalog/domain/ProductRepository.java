package com.norte.catalog.domain;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/** Productos y servicios; RLS filtra por tenant. */
public interface ProductRepository extends JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {

	boolean existsByReference(String reference);

	boolean existsByReferenceAndIdNot(String reference, UUID id);

}
