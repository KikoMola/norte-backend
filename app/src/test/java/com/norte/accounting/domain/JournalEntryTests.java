package com.norte.accounting.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.norte.accounting.domain.JournalEntry.Kind;
import com.norte.accounting.domain.JournalEntry.Origin;
import com.norte.accounting.domain.JournalEntryLine.Amount;
import com.norte.shared.domain.Money;
import org.junit.jupiter.api.Test;

/** Un asiento cuadra o no existe (paso 5.2). */
class JournalEntryTests {

	private static final UUID BANKS = UUID.randomUUID();

	private static final UUID SALES = UUID.randomUUID();

	@Test
	void debitAndCreditComeFromTheSign() {
		JournalEntry entry = post(new Amount(BANKS, Money.euros("100")), new Amount(SALES, Money.euros("-100")));

		assertThat(entry.total()).isEqualTo(Money.euros("100"));
		assertThat(entry.amounts().get(1).credit()).isEqualTo(Money.euros("100"));
		assertThat(entry.amounts().get(1).debit().isZero()).isTrue();
		assertThat(JournalEntryLine.opposite(entry.amounts()).getFirst().credit()).isEqualTo(Money.euros("100"));
	}

	@Test
	void anUnbalancedOrSingleLineEntryIsRejected() {
		assertThatThrownBy(() -> post(new Amount(BANKS, Money.euros("100")), new Amount(SALES, Money.euros("-99.99"))))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> post(new Amount(BANKS, Money.euros("100"))))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new Amount(BANKS, Money.euros("0"))).isInstanceOf(IllegalArgumentException.class);
	}

	private static JournalEntry post(Amount... amounts) {
		return JournalEntry.post(UUID.randomUUID(), "AS2026-00001", 2026, LocalDate.of(2026, 3, 1), Kind.MANUAL, "Venta",
				Origin.NONE, List.of(amounts), Instant.EPOCH);
	}

}
