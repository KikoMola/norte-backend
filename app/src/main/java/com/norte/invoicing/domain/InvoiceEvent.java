package com.norte.invoicing.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Entrada del registro de eventos de una factura (paso 1.13): alta, cambios del borrador, emisión, envío y cobros, con
 * quién y cuándo. Solo se añaden; nunca se cambian.
 */
@Entity
@Table(schema = "invoicing", name = "invoice_event")
public class InvoiceEvent {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "invoice_id", nullable = false, updatable = false)
	private UUID invoiceId;

	@Column(nullable = false, updatable = false)
	private String kind;

	@Column(name = "occurred_at", nullable = false, updatable = false)
	private Instant occurredAt;

	@Column(name = "user_id", updatable = false)
	private String userId;

	@Column(name = "user_name", updatable = false)
	private String userName;

	@Column(updatable = false, length = 500)
	private String detail;

	protected InvoiceEvent() {
	}

	public InvoiceEvent(UUID tenantId, UUID invoiceId, Kind kind, Instant at, String userId, String userName,
			String detail) {
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.invoiceId = Objects.requireNonNull(invoiceId, "invoiceId");
		this.kind = kind.code();
		this.occurredAt = at.truncatedTo(ChronoUnit.MICROS);
		this.userId = userId;
		this.userName = userName;
		this.detail = detail;
	}

	public Kind kind() {
		return Kind.fromCode(kind);
	}

	public Instant occurredAt() {
		return occurredAt;
	}

	public Optional<String> userId() {
		return Optional.ofNullable(userId);
	}

	public Optional<String> userName() {
		return Optional.ofNullable(userName);
	}

	public Optional<String> detail() {
		return Optional.ofNullable(detail);
	}

	public enum Kind {

		CREATED("created"), UPDATED("updated"), ISSUED("issued"), SENT("sent"), PAYMENT("payment"),
		PAYMENT_REMOVED("payment_removed");

		private final String code;

		Kind(String code) {
			this.code = code;
		}

		public String code() {
			return code;
		}

		public static Kind fromCode(String code) {
			for (Kind kind : values()) {
				if (kind.code.equals(code)) {
					return kind;
				}
			}
			throw new IllegalArgumentException("Unknown invoice event: " + code);
		}

	}

}
