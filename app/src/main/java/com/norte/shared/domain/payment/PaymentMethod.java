package com.norte.shared.domain.payment;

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
 * Forma de pago del tenant (paso 1.12): «Transferencia a 30 días», «Recibo 30-60». Sus vencimientos
 * ({@link PaymentInstallment}) se guardan aparte y se reparten con {@link PaymentTerms}.
 */
@Entity
@Audited
@Table(schema = "shared", name = "payment_method")
public class PaymentMethod {

	public static final int NAME_MAX_LENGTH = 100;

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, length = NAME_MAX_LENGTH)
	private String name;

	@Column(nullable = false)
	private String means;

	@Column(name = "is_default", nullable = false)
	private boolean byDefault;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected PaymentMethod() {
	}

	public static PaymentMethod create(UUID tenantId, String name, Means means, Instant now) {
		var method = new PaymentMethod();
		method.id = UUID.randomUUID();
		method.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		method.createdAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
		method.update(name, means, now);
		return method;
	}

	/** Cambia nombre y medio y marca el cambio, aunque solo hayan cambiado los vencimientos: así sube la versión. */
	public void update(String name, Means means, Instant now) {
		if (name == null || name.isBlank() || name.length() > NAME_MAX_LENGTH) {
			throw new IllegalArgumentException("Payment method name must be 1.." + NAME_MAX_LENGTH + " characters");
		}
		this.name = name;
		this.means = Objects.requireNonNull(means, "means").code();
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

	public String name() {
		return name;
	}

	public Means means() {
		return Means.fromCode(means).orElseThrow();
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

	/** Cómo se paga. El código es el del contrato y la base de datos. */
	public enum Means {

		TRANSFER("transfer"), DIRECT_DEBIT("direct_debit"), CARD("card"), CASH("cash"), OTHER("other");

		private final String code;

		Means(String code) {
			this.code = code;
		}

		public String code() {
			return code;
		}

		public static Optional<Means> fromCode(String code) {
			return Arrays.stream(values()).filter(means -> means.code.equals(code)).findFirst();
		}

	}

}
