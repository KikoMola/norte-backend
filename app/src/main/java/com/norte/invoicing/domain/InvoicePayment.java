package com.norte.invoicing.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.norte.shared.domain.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Cobro manual de una factura emitida (paso 1.17): fecha, importe y forma de pago. */
@Entity
@Table(schema = "invoicing", name = "invoice_payment")
public class InvoicePayment {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "invoice_id", nullable = false, updatable = false)
	private UUID invoiceId;

	@Column(name = "paid_on", nullable = false, updatable = false)
	private LocalDate paidOn;

	@Column(nullable = false, updatable = false, precision = 19, scale = 2)
	private BigDecimal amount;

	@Column(name = "payment_method_id", updatable = false)
	private UUID paymentMethodId;

	@Column(updatable = false, length = 200)
	private String note;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected InvoicePayment() {
	}

	public InvoicePayment(UUID tenantId, UUID invoiceId, LocalDate paidOn, Money amount, UUID paymentMethodId,
			String note, Instant now) {
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.invoiceId = Objects.requireNonNull(invoiceId, "invoiceId");
		this.paidOn = Objects.requireNonNull(paidOn, "paidOn");
		this.amount = amount.amount().setScale(2);
		this.paymentMethodId = paymentMethodId;
		this.note = note;
		this.createdAt = now.truncatedTo(ChronoUnit.MICROS);
	}

	public UUID id() {
		return id;
	}

	public UUID invoiceId() {
		return invoiceId;
	}

	public LocalDate paidOn() {
		return paidOn;
	}

	public Money amount() {
		return Money.of(amount, Money.EUR);
	}

	public Optional<UUID> paymentMethodId() {
		return Optional.ofNullable(paymentMethodId);
	}

	public Optional<String> note() {
		return Optional.ofNullable(note);
	}

}
