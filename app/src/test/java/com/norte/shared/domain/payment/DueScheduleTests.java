package com.norte.shared.domain.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import org.junit.jupiter.api.Test;

/** Lo pagado cubre primero el vencimiento más antiguo (paso 4.2). */
class DueScheduleTests {

	private static final List<Due> DUES = List.of(new Due(LocalDate.of(2026, 1, 31), Money.euros("50")),
			new Due(LocalDate.of(2026, 2, 28), Money.euros("50")));

	@Test
	void paymentsCoverTheOldestDueFirst() {
		var schedule = new DueSchedule(DUES, Money.euros("60"));

		assertThat(schedule.paidOf(0)).isEqualTo(Money.euros("50"));
		assertThat(schedule.paidOf(1)).isEqualTo(Money.euros("10"));
		assertThat(schedule.next()).contains(DUES.get(1));
	}

	@Test
	void nothingIsNextOnceEverythingIsPaid() {
		assertThat(new DueSchedule(DUES, Money.euros("100")).next()).isEmpty();
		assertThat(new DueSchedule(DUES, Money.zero(Money.EUR)).next()).contains(DUES.get(0));
	}

}
