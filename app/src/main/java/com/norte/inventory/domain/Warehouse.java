package com.norte.inventory.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** Almacén (paso 7.1). Las recepciones y los albaranes mueven el principal. */
@Entity
@Table(schema = "inventory", name = "warehouse")
public class Warehouse {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, length = 100)
	private String name;

	@Column(length = 200)
	private String address;

	@Column(name = "is_default", nullable = false)
	private boolean byDefault;

	@Column(nullable = false)
	private boolean archived;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected Warehouse() {
	}

	public Warehouse(UUID tenantId, String name, String address, boolean byDefault, Instant now) {
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.createdAt = now.truncatedTo(ChronoUnit.MICROS);
		update(name, address, byDefault, false, now);
	}

	public void update(String name, String address, boolean byDefault, boolean archived, Instant now) {
		if (byDefault && archived) {
			throw new IllegalArgumentException("The default warehouse cannot be archived");
		}
		this.name = Objects.requireNonNull(name, "name");
		this.address = address;
		this.byDefault = byDefault;
		this.archived = archived;
		this.updatedAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	/** Otro pasa a ser el principal. */
	public void stepDown() {
		this.byDefault = false;
	}

	public UUID id() {
		return id;
	}

	public String name() {
		return name;
	}

	public Optional<String> address() {
		return Optional.ofNullable(address);
	}

	public boolean isDefault() {
		return byDefault;
	}

	public boolean isArchived() {
		return archived;
	}

	public long version() {
		return version == null ? 0 : version;
	}

}
