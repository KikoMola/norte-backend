package com.norte.purchasing.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Vencimiento de una factura de proveedor, calculado con su forma de pago al registrarla. */
@Entity
@Table(schema = "purchasing", name = "supplier_invoice_due")
public class SupplierInvoiceDue {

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

	protected SupplierInvoiceDue() {
	}

	SupplierInvoiceDue(UUID tenantId, int position, Due due) {
		this.id = UUID.randomUUID();
		this.tenantId = tenantId;
		this.position = (short) position;
		this.dueDate = due.date();
		this.amount = due.amount().amount();
	}

	int position() {
		return position;
	}

	Due toDue() {
		return new Due(dueDate, Money.of(amount, Money.EUR));
	}

}
