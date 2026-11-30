package com.norte.shared.domain.payment;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

import com.norte.shared.domain.payment.PaymentTerms.Installment;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.envers.Audited;

/** Vencimiento de una {@link PaymentMethod}, en su posición: a tantos días por un porcentaje del total. */
@Entity
@Audited
@Table(schema = "shared", name = "payment_installment")
public class PaymentInstallment {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "payment_method_id", nullable = false, updatable = false)
	private UUID paymentMethodId;

	@Column(nullable = false, updatable = false)
	private short position;

	@Column(nullable = false, updatable = false)
	private int days;

	@Column(nullable = false, updatable = false, precision = 5, scale = 2)
	private BigDecimal percentage;

	protected PaymentInstallment() {
	}

	public PaymentInstallment(UUID tenantId, UUID paymentMethodId, int position, Installment installment) {
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.paymentMethodId = Objects.requireNonNull(paymentMethodId, "paymentMethodId");
		this.position = (short) position;
		this.days = installment.days();
		this.percentage = installment.percentage();
	}

	public UUID paymentMethodId() {
		return paymentMethodId;
	}

	public int position() {
		return position;
	}

	public Installment toInstallment() {
		return new Installment(days, percentage);
	}

}
