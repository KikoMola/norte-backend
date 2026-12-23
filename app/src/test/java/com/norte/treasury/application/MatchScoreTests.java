package com.norte.treasury.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.norte.shared.domain.Money;
import org.junit.jupiter.api.Test;

/** Propuestas de conciliación (paso 4.5). */
class MatchScoreTests {

	@Test
	void theInvoiceNumberInTheConceptIsTheBestClue() {
		int byNumber = score("Pago fra F2026/0012", "121", "F2026-0012", "Turia S.L.", "121");
		int byName = score("TRANSF. DISTRIBUCIONES TURIA SL", "121", "F2026-0099", "Distribuciones Turia S.L.", "121");
		int byAmount = score("INGRESO EN CUENTA", "121", "F2026-0099", "Turia S.L.", "121");

		assertThat(byNumber).isGreaterThan(byName);
		assertThat(byName).isGreaterThan(byAmount);
		assertThat(byAmount).isPositive();
	}

	@Test
	void aGenericWordOrAShortNumberProvesNothing() {
		assertThat(score("DISTRIBUCIONES LEVANTE", "50", "7", "Distribuciones Turia S.L.", "121")).isZero();
		assertThat(score("RECIBO 7", "50", "7", "Turia S.L.", "121")).isZero();
	}

	@Test
	void aSmallerAmountFromTheSameCompanyMayBeAPartialPayment() {
		assertThat(score("TURIA", "50", "F2026-0012", "Turia S.L.", "121")).isPositive();
		assertThat(score("TURIA", "500", "F2026-0012", "Turia S.L.", "121")).isZero();
	}

	private static int score(String concept, String amount, String number, String party, String outstanding) {
		return MatchScore.of(concept, Money.euros(amount), number, party, Money.euros(outstanding));
	}

}
