package com.norte.shared.domain.payment;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.PaymentTerms.Due;

/**
 * Vencimientos de una factura y lo que se ha pagado de ella (paso 4.2). Lo pagado cubre primero los vencimientos más
 * antiguos.
 */
public record DueSchedule(List<Due> dues, Money paid) {

	/** El primer vencimiento sin cubrir del todo. */
	public Optional<Due> next() {
		for (int i = 0; i < dues.size(); i++) {
			if (dues.get(i).amount().isGreaterThan(paidOf(i))) {
				return Optional.of(dues.get(i));
			}
		}
		return Optional.empty();
	}

	/** Cuánto hay pagado del vencimiento {@code index}. */
	public Money paidOf(int index) {
		BigDecimal left = paid.amount();
		for (int i = 0; i < index; i++) {
			left = left.subtract(dues.get(i).amount().amount());
		}
		return Money.of(left.max(BigDecimal.ZERO).min(dues.get(index).amount().amount()), Money.EUR);
	}

}
