package com.norte.catalog.domain;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Familia de productos (paso 3.2): agrupa el catálogo y permite dar un descuento a todos los suyos en una tarifa. */
@Entity
@Table(schema = "catalog", name = "product_family")
public class ProductFamily {

	public static final int NAME_MAX_LENGTH = 60;

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, length = NAME_MAX_LENGTH)
	private String name;

	protected ProductFamily() {
	}

	public static ProductFamily create(UUID tenantId, String name) {
		var family = new ProductFamily();
		family.id = UUID.randomUUID();
		family.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		family.rename(name);
		return family;
	}

	public void rename(String name) {
		this.name = Objects.requireNonNull(name, "name");
	}

	public UUID id() {
		return id;
	}

	public String name() {
		return name;
	}

}
