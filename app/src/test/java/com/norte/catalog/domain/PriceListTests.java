package com.norte.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.norte.catalog.domain.PriceList.Price;
import com.norte.catalog.domain.PriceList.Rule;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import org.junit.jupiter.api.Test;

/** Qué regla de una tarifa manda (paso 3.2). */
class PriceListTests {

	private static final UUID TILE = UUID.randomUUID();

	private static final UUID GROUT = UUID.randomUUID();

	private static final UUID CERAMICS = UUID.randomUUID();

	private static final Money CATALOG = Money.euros("20");

	@Test
	void aProductRuleWinsOverItsFamilyAndTheFamilyOverTheGeneralDiscount() {
		PriceList list = list(new Rule(null, CERAMICS, null, Percentage.of(10)),
				new Rule(TILE, null, Money.euros("17.5"), null));

		assertThat(list.priceOf(TILE, CERAMICS, CATALOG)).isEqualTo(new Price(Money.euros("17.5"), Percentage.ZERO));
		assertThat(list.priceOf(GROUT, CERAMICS, CATALOG)).isEqualTo(new Price(CATALOG, Percentage.of(10)));
		assertThat(list.priceOf(GROUT, null, CATALOG)).isEqualTo(new Price(CATALOG, Percentage.of(5)));
	}

	@Test
	void aRuleIsForOneThingAndSetsOneThing() {
		assertThatThrownBy(() -> new Rule(TILE, CERAMICS, null, Percentage.of(1)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new Rule(null, CERAMICS, Money.euros("1"), null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new Rule(TILE, null, Money.euros("1"), Percentage.of(1)))
			.isInstanceOf(IllegalArgumentException.class);
	}

	private static PriceList list(Rule... rules) {
		return PriceList.create(UUID.randomUUID(), "Mayoristas", Percentage.of(5), List.of(rules), Instant.now());
	}

}
