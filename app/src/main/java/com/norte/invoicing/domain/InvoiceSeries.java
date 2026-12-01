package com.norte.invoicing.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * Serie de facturación (paso 1.13): un código corto («F», «R») que precede al número. Cada serie numera por su cuenta
 * y por ejercicio; las rectificativas van en una serie propia.
 */
@Entity
@Table(schema = "invoicing", name = "invoice_series")
public class InvoiceSeries {

	private static final Pattern CODE = Pattern.compile("[A-Z0-9]{1,10}");

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false)
	private String code;

	@Column(nullable = false)
	private String name;

	@Column(name = "is_rectifying", nullable = false)
	private boolean rectifying;

	@Column(name = "is_default", nullable = false)
	private boolean byDefault;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected InvoiceSeries() {
	}

	public static InvoiceSeries create(UUID tenantId, String code, String name, boolean rectifying, boolean byDefault,
			Instant now) {
		if (code == null || !CODE.matcher(code).matches()) {
			throw new IllegalArgumentException("Series code must be 1..10 capital letters or digits");
		}
		var series = new InvoiceSeries();
		series.id = UUID.randomUUID();
		series.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		series.code = code;
		series.name = Objects.requireNonNull(name, "name");
		series.rectifying = rectifying;
		series.byDefault = byDefault;
		series.createdAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
		series.updatedAt = series.createdAt;
		return series;
	}

	/** Número completo: {@code F2026-00001} (ADR 0010). */
	public String format(int fiscalYear, int number) {
		return "%s%d-%05d".formatted(code, fiscalYear, number);
	}

	public UUID id() {
		return id;
	}

	public String code() {
		return code;
	}

	public String name() {
		return name;
	}

	public boolean isRectifying() {
		return rectifying;
	}

	public boolean isDefault() {
		return byDefault;
	}

}
