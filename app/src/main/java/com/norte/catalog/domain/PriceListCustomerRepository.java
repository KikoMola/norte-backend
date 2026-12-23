package com.norte.catalog.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Clientes de cada tarifa; RLS filtra por tenant. */
public interface PriceListCustomerRepository extends JpaRepository<PriceListCustomer, UUID> {

	List<PriceListCustomer> findByPriceListId(UUID priceListId);

}
