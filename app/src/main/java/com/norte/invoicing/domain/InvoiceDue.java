package com.norte.invoicing.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Vencimiento de una factura emitida, calculado con su forma de pago al emitir. */
@Entity
@Table(schema = "invoicing", name = "invoice_due")
public class InvoiceDue {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, updatable = false)
	private short position;

	@Column(name = "due_date", nullable = false, updatable = false)
	private LocalDate dueDate;

	@Column(nullable = false, updatable = false, precision = 19, scale = 2)
	private BigDecimal amount;

	protected InvoiceDue() {
	}

	InvoiceDue(UUID tenantId, int position, Due due) {
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.position = (short) position;
		this.dueDate = due.date();
		this.amount = due.amount().amount();
	}

	public int position() {
		return position;
	}

	public Due toDue() {
		return new Due(dueDate, Money.of(amount, Money.EUR));
	}

}
