package com.norte.shared.domain.payment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.norte.shared.domain.Money;

/**
 * Vencimientos de una forma de pago (paso 1.12): uno o varios, a días crecientes desde la fecha de la factura, cuyos
 * porcentajes suman exactamente 100.
 *
 * <p>Al repartir un total, cada vencimiento se redondea a céntimos y el último se lleva la diferencia, así la suma de
 * los vencimientos es siempre el total, sin un céntimo de más ni de menos.
 */
public record PaymentTerms(List<Installment> installments) {

	public static final int MAX_INSTALLMENTS = 12;

	public static final int MAX_DAYS = 365;

	private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

	public PaymentTerms {
		installments = List.copyOf(Objects.requireNonNull(installments, "installments"));
		if (installments.isEmpty() || installments.size() > MAX_INSTALLMENTS) {
			throw new IllegalArgumentException("Payment terms need 1.." + MAX_INSTALLMENTS + " installments");
		}
		for (int i = 1; i < installments.size(); i++) {
			if (installments.get(i).days() <= installments.get(i - 1).days()) {
				throw new IllegalArgumentException("Installment days must be strictly increasing");
			}
		}
		BigDecimal total = installments.stream().map(Installment::percentage).reduce(BigDecimal.ZERO, BigDecimal::add);
		if (total.compareTo(ONE_HUNDRED) != 0) {
			throw new IllegalArgumentException("Installment percentages must add up to 100, not " + total.toPlainString());
		}
	}

	/** Un solo vencimiento a {@code days} días por el total. */
	public static PaymentTerms single(int days) {
		return new PaymentTerms(List.of(new Installment(days, ONE_HUNDRED)));
	}

	/** Reparte {@code total} (ya en céntimos) en sus fechas de vencimiento desde {@code issueDate}. */
	public List<Due> schedule(LocalDate issueDate, Money total) {
		Objects.requireNonNull(issueDate, "issueDate");
		if (!total.isRounded()) {
			throw new IllegalArgumentException("The total to schedule must be rounded to cents");
		}
		var dues = new ArrayList<Due>(installments.size());
		Money assigned = Money.zero(total.currency());
		for (int i = 0; i < installments.size(); i++) {
			Installment installment = installments.get(i);
			boolean last = i == installments.size() - 1;
			Money amount = last ? total.minus(assigned)
					: total.timesRounded(installment.percentage().divide(ONE_HUNDRED, 4, RoundingMode.UNNECESSARY));
			assigned = assigned.plus(amount);
			dues.add(new Due(issueDate.plusDays(installment.days()), amount));
		}
		return List.copyOf(dues);
	}

	/** A {@code days} días de la factura, por {@code percentage} del total (hasta 2 decimales, mayor que 0). */
	public record Installment(int days, BigDecimal percentage) {

		public Installment {
			Objects.requireNonNull(percentage, "percentage");
			if (days < 0 || days > MAX_DAYS) {
				throw new IllegalArgumentException("Installment days must be 0.." + MAX_DAYS);
			}
			if (percentage.signum() <= 0 || percentage.compareTo(ONE_HUNDRED) > 0
					|| percentage.stripTrailingZeros().scale() > 2) {
				throw new IllegalArgumentException("Installment percentage must be > 0, <= 100, with 2 decimals at most");
			}
			percentage = percentage.setScale(2, RoundingMode.UNNECESSARY);
		}

	}

	/** Un vencimiento ya calculado: fecha e importe. */
	public record Due(LocalDate date, Money amount) {
	}

}
