package com.norte.shared.domain.tax;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.tax.TaxRatePeriod.Rate;
import org.junit.jupiter.api.Test;

/** Tramo vigente de un tipo impositivo (paso 1.12). */
class TaxRatePeriodTests {

	private static final Rate EIGHTEEN = new Rate(LocalDate.of(2010, 7, 1), Percentage.of(18),
			Optional.of(Percentage.of("4")));

	private static final Rate TWENTY_ONE = new Rate(LocalDate.of(2012, 9, 1), Percentage.of(21),
			Optional.of(Percentage.of("5.2")));

	private static final List<Rate> GENERAL = List.of(TWENTY_ONE, EIGHTEEN);

	@Test
	void takesTheLatestPeriodThatHasAlreadyStarted() {
		assertThat(Rate.inEffect(GENERAL, LocalDate.of(2026, 11, 30))).contains(TWENTY_ONE);
		assertThat(Rate.inEffect(GENERAL, LocalDate.of(2012, 8, 31))).contains(EIGHTEEN);
	}

	@Test
	void aPeriodRulesFromItsFirstDay() {
		assertThat(Rate.inEffect(GENERAL, LocalDate.of(2012, 9, 1))).contains(TWENTY_ONE);
	}

	@Test
	void beforeEveryPeriodThereIsNoRate() {
		assertThat(Rate.inEffect(GENERAL, LocalDate.of(2009, 1, 1))).isEmpty();
		assertThat(Rate.inEffect(List.of(), LocalDate.of(2026, 1, 1))).isEmpty();
	}

}
