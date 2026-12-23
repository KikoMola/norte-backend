package com.norte.catalog.domain;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Tarifa de un cliente: como mucho una, por eso la clave es la empresa. */
@Entity
@Table(schema = "catalog", name = "price_list_customer")
public class PriceListCustomer {

	@Id
	@Column(name = "company_id")
	private UUID companyId;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "price_list_id", nullable = false)
	private UUID priceListId;

	protected PriceListCustomer() {
	}

	public PriceListCustomer(UUID tenantId, UUID companyId, UUID priceListId) {
		this.tenantId = tenantId;
		this.companyId = companyId;
		this.priceListId = priceListId;
	}

	public void moveTo(UUID priceListId) {
		this.priceListId = priceListId;
	}

	public UUID companyId() {
		return companyId;
	}

	public UUID priceListId() {
		return priceListId;
	}

}
