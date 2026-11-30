package com.norte.shared.domain.tax;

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
 * Tipo impositivo del tenant (paso 1.12): «IVA general», «IRPF profesionales». Es lo que referencian los productos; su
 * porcentaje cambia con la ley y va en tramos de vigencia ({@link TaxRatePeriod}), que se guardan aparte.
 */
@Entity
@Audited
@Table(schema = "shared", name = "tax_type")
public class TaxType {

	public static final int NAME_MAX_LENGTH = 100;

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, updatable = false)
	private String kind;

	@Column(nullable = false, length = NAME_MAX_LENGTH)
	private String name;

	@Column(name = "is_default", nullable = false)
	private boolean byDefault;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected TaxType() {
	}

	public static TaxType create(UUID tenantId, Kind kind, String name, Instant now) {
		var type = new TaxType();
		type.id = UUID.randomUUID();
		type.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		type.kind = Objects.requireNonNull(kind, "kind").code();
		type.createdAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
		type.rename(name, now);
		return type;
	}

	/** Cambia el nombre y marca el cambio, aunque solo hayan cambiado los tramos: así sube la versión del tipo. */
	public void rename(String name, Instant now) {
		if (name == null || name.isBlank() || name.length() > NAME_MAX_LENGTH) {
			throw new IllegalArgumentException("Tax type name must be 1.." + NAME_MAX_LENGTH + " characters");
		}
		this.name = name;
		this.updatedAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
	}

	public void setDefault(boolean byDefault) {
		this.byDefault = byDefault;
	}

	public UUID id() {
		return id;
	}

	public UUID tenantId() {
		return tenantId;
	}

	public Kind kind() {
		return Kind.fromCode(kind).orElseThrow();
	}

	public String name() {
		return name;
	}

	public boolean isDefault() {
		return byDefault;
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

	/** Clase de impuesto. El código es el del contrato y la base de datos. */
	public enum Kind {

		/** IVA; sus tramos llevan también el recargo de equivalencia. */
		VAT("vat"),

		/** Retención de IRPF: se resta del total a cobrar. */
		WITHHOLDING("withholding");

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

}
