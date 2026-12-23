package com.norte.catalog.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.envers.Audited;

/**
 * Producto o servicio del catálogo (paso 1.11): lo que se pone en una línea de factura. El precio es sin impuestos y
 * el IVA es una referencia a un tipo impositivo (paso 1.12), cuyo porcentaje vigente se toma al facturar. No se borra:
 * se archiva.
 */
@Entity
@Audited
@Table(schema = "catalog", name = "product")
public class Product {

	public static final int REFERENCE_MAX_LENGTH = 30;

	public static final int NAME_MAX_LENGTH = 200;

	public static final int DESCRIPTION_MAX_LENGTH = 1000;

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false)
	private String kind;

	@Column(nullable = false, length = REFERENCE_MAX_LENGTH)
	private String reference;

	@Column(nullable = false, length = NAME_MAX_LENGTH)
	private String name;

	@Column(length = DESCRIPTION_MAX_LENGTH)
	private String description;

	@Column(nullable = false)
	private String unit;

	@Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
	private BigDecimal unitPrice;

	@Column(name = "tax_type_id", nullable = false)
	private UUID taxTypeId;

	@Column(name = "family_id")
	private UUID familyId;

	@Column(nullable = false)
	private boolean archived;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected Product() {
	}

	public static Product create(UUID tenantId, Details details, Instant now) {
		var product = new Product();
		product.id = UUID.randomUUID();
		product.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		product.createdAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
		product.update(details, now);
		return product;
	}

	/** Sustituye todos los datos; ya llegan validados (referencia en mayúsculas, precio no negativo). */
	public void update(Details details, Instant now) {
		Objects.requireNonNull(details, "details");
		if (details.unitPrice().signum() < 0) {
			throw new IllegalArgumentException("Unit price must not be negative");
		}
		this.kind = details.kind().code();
		this.reference = details.reference();
		this.name = details.name();
		this.description = details.description();
		this.unit = details.unit().code();
		this.unitPrice = details.unitPrice();
		this.taxTypeId = details.taxTypeId();
		this.familyId = details.familyId();
		this.archived = details.archived();
		this.updatedAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
	}

	public UUID id() {
		return id;
	}

	public Details details() {
		return new Details(Kind.fromCode(kind).orElseThrow(), reference, name, description,
				Unit.fromCode(unit).orElseThrow(), unitPrice, taxTypeId, familyId, archived);
	}

	public String name() {
		return name;
	}

	public long version() {
		return version == null ? 0 : version;
	}

	public Instant createdAt() {
		return createdAt;
	}

	public Instant updatedAt() {
		return updatedAt;
	}

	/**
	 * Datos editables.
	 * @param unitPrice en euros, sin impuestos
	 * @param taxTypeId tipo impositivo de IVA
	 * @param familyId familia (paso 3.2), o {@code null}
	 */
	public record Details(Kind kind, String reference, String name, String description, Unit unit,
			BigDecimal unitPrice, UUID taxTypeId, UUID familyId, boolean archived) {

		public Details {
			Objects.requireNonNull(kind, "kind");
			Objects.requireNonNull(reference, "reference");
			Objects.requireNonNull(name, "name");
			Objects.requireNonNull(unit, "unit");
			Objects.requireNonNull(unitPrice, "unitPrice");
			Objects.requireNonNull(taxTypeId, "taxTypeId");
		}

	}

	public enum Kind {

		PRODUCT("product"), SERVICE("service");

		private final String code;

		Kind(String code) {
			this.code = code;
		}

		public String code() {
			return code;
		}

		public static Optional<Kind> fromCode(String code) {
			return Arrays.stream(values()).filter(kind -> kind.code.equals(code)).findFirst();
		}

	}

	/** Unidad de venta; el código es el del contrato y la base de datos. */
	public enum Unit {

		UNIT("unit"), HOUR("hour"), DAY("day"), MONTH("month"), KG("kg"), KM("km"), M("m"), M2("m2"), L("l");

		private final String code;

		Unit(String code) {
			this.code = code;
		}

		public String code() {
			return code;
		}

		public static Optional<Unit> fromCode(String code) {
			return Arrays.stream(values()).filter(unit -> unit.code.equals(code)).findFirst();
		}

	}

}
