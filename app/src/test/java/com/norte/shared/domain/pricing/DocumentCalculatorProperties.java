package com.norte.shared.domain.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import com.norte.shared.domain.pricing.DocumentCalculator.Line;
import com.norte.shared.domain.pricing.DocumentCalculator.TaxLine;
import com.norte.shared.domain.pricing.DocumentCalculator.TaxLine.Kind;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;


/** Totales de una factura con el redondeo del ADR 0010 (pasos 1.16 y 1.20). */
class DocumentCalculatorProperties {

	private static final Percentage GENERAL = Percentage.of(21);

	private static final Percentage REDUCED = Percentage.of(10);

	private static final Percentage SUPER_REDUCED = Percentage.of(4);

	private static final BigDecimal HALF_CENT = new BigDecimal("0.005");

	@Example
	void groupsTheBasesByRateAndRoundsEachQuotaOnce() {
		// Tres líneas al 21 % que, redondeando por línea, darían un céntimo más (0,07 × 3 = 0,21 frente a 0,20).
		Totals totals = DocumentCalculator.calculate(List.of(line("1", "0.33", GENERAL), line("1", "0.33", GENERAL),
				line("1", "0.33", GENERAL), line("2", "15.50", REDUCED)), false, Optional.empty());

		assertThat(totals.taxes()).containsExactly(
				new TaxLine(Kind.VAT, GENERAL, Money.euros("0.99"), Money.euros("0.21")),
				new TaxLine(Kind.VAT, REDUCED, Money.euros("31.00"), Money.euros("3.10")));
		assertThat(totals.base()).isEqualTo(Money.euros("31.99"));
		assertThat(totals.vat()).isEqualTo(Money.euros("3.31"));
		assertThat(totals.total()).isEqualTo(Money.euros("35.30"));
	}

	@Example
	void addsTheEquivalenceSurchargeOfEachRateWhenTheCustomerIsUnderIt() {
		Totals totals = DocumentCalculator.calculate(List.of(
				new Line(new BigDecimal("10"), Money.euros("100"), Percentage.ZERO, GENERAL, Percentage.of("5.2")),
				new Line(new BigDecimal("5"), Money.euros("20"), Percentage.ZERO, SUPER_REDUCED, Percentage.of("0.5"))),
				true, Optional.empty());

		assertThat(totals.taxes()).containsExactly(
				new TaxLine(Kind.VAT, GENERAL, Money.euros("1000.00"), Money.euros("210.00")),
				new TaxLine(Kind.VAT, SUPER_REDUCED, Money.euros("100.00"), Money.euros("4.00")),
				new TaxLine(Kind.SURCHARGE, Percentage.of("5.2"), Money.euros("1000.00"), Money.euros("52.00")),
				new TaxLine(Kind.SURCHARGE, Percentage.of("0.5"), Money.euros("100.00"), Money.euros("0.50")));
		assertThat(totals.total()).isEqualTo(Money.euros("1366.50"));
	}

	@Example
	void withoutTheSurchargeRegimeTheSurchargeRatesAreIgnored() {
		Totals totals = DocumentCalculator.calculate(List.of(
				new Line(BigDecimal.ONE, Money.euros("100"), Percentage.ZERO, GENERAL, Percentage.of("5.2"))), false,
				Optional.empty());

		assertThat(totals.surcharge()).isEqualTo(Money.euros("0"));
		assertThat(totals.taxes()).extracting(TaxLine::kind).containsExactly(Kind.VAT);
	}

	@Example
	void theWithholdingIsOnTheSumOfTheBasesAndSubtracts() {
		Totals totals = DocumentCalculator.calculate(
				List.of(line("10", "60", GENERAL), line("1", "33.33", GENERAL)), false, Optional.of(Percentage.of(15)));

		assertThat(totals.base()).isEqualTo(Money.euros("633.33"));
		assertThat(totals.vat()).isEqualTo(Money.euros("133.00"));
		assertThat(totals.withholding()).isEqualTo(Money.euros("95.00"));
		assertThat(totals.taxes().getLast())
			.isEqualTo(new TaxLine(Kind.WITHHOLDING, Percentage.of(15), Money.euros("633.33"), Money.euros("95.00")));
		assertThat(totals.total()).isEqualTo(Money.euros("671.33"));
	}

	@Example
	void appliesTheDiscountBeforeRoundingTheLineBaseOnce() {
		// 3 × 19,99 × (1 − 12,5 %) = 52,47375 → 52,47: un solo redondeo.
		var discounted = new Line(new BigDecimal("3"), Money.euros("19.99"), Percentage.of("12.5"), GENERAL,
				Percentage.ZERO);

		assertThat(discounted.base()).isEqualTo(Money.euros("52.47"));
	}

	@Example
	void aRectifyingLineWithANegativeQuantityGivesNegativeTotals() {
		Totals totals = DocumentCalculator.calculate(List.of(line("-2", "50", GENERAL)), false, Optional.empty());

		assertThat(totals.base()).isEqualTo(Money.euros("-100.00"));
		assertThat(totals.vat()).isEqualTo(Money.euros("-21.00"));
		assertThat(totals.total()).isEqualTo(Money.euros("-121.00"));
	}

	@Property
	void everyAmountIsInCentsAndTheTotalAddsUp(@ForAll("lineLists") List<Line> lines,
			@ForAll boolean surcharge, @ForAll("withholdings") Optional<Percentage> withholding) {
		Totals totals = DocumentCalculator.calculate(lines, surcharge, withholding);

		assertThat(List.of(totals.base(), totals.vat(), totals.surcharge(), totals.withholding(), totals.total()))
			.allSatisfy(amount -> assertThat(amount.isRounded()).isTrue());
		assertThat(totals.total())
			.isEqualTo(totals.base().plus(totals.vat()).plus(totals.surcharge()).minus(totals.withholding()));
		assertThat(totals.lineBases().stream().reduce(Money.zero(Money.EUR), Money::plus)).isEqualTo(totals.base());
	}

	@Property
	void eachQuotaIsWithinHalfACentOfItsExactValue(@ForAll("lineLists") List<Line> lines,
			@ForAll boolean surcharge, @ForAll("withholdings") Optional<Percentage> withholding) {
		Totals totals = DocumentCalculator.calculate(lines, surcharge, withholding);

		assertThat(totals.taxes()).allSatisfy(tax -> {
			BigDecimal exact = tax.base().amount().multiply(tax.rate().fraction());
			assertThat(tax.amount().amount().subtract(exact).abs()).isLessThanOrEqualTo(HALF_CENT);
		});
	}

	@Property
	void theVatOfEachRateIsTheSameWhateverTheOrderOfTheLines(
			@ForAll("lineLists") List<Line> lines) {
		Totals forward = DocumentCalculator.calculate(lines, true, Optional.empty());
		Totals backward = DocumentCalculator.calculate(lines.reversed(), true, Optional.empty());

		assertThat(backward.total()).isEqualTo(forward.total());
		assertThat(backward.taxes()).containsExactlyInAnyOrderElementsOf(forward.taxes());
	}

	@Provide
	Arbitrary<Line> lines() {
		Arbitrary<BigDecimal> quantities = Arbitraries.integers()
			.between(1, 100_000)
			.map(thousandths -> BigDecimal.valueOf(thousandths, 3));
		Arbitrary<Money> prices = Arbitraries.longs()
			.between(0, 100_000_000)
			.map(tenThousandths -> Money.of(BigDecimal.valueOf(tenThousandths, 4), Money.EUR));
		Arbitrary<Percentage> discounts = Arbitraries.integers()
			.between(0, 10_000)
			.map(hundredths -> new Percentage(BigDecimal.valueOf(hundredths, 2)));
		Arbitrary<Integer> vat = Arbitraries.of(0, 1, 2, 3);
		return Combinators.combine(quantities, prices, discounts, vat).as((quantity, price, discount, index) -> {
			Percentage[][] rates = { { GENERAL, Percentage.of("5.2") }, { REDUCED, Percentage.of("1.4") },
					{ SUPER_REDUCED, Percentage.of("0.5") }, { Percentage.ZERO, Percentage.ZERO } };
			return new Line(quantity, price, discount, rates[index][0], rates[index][1]);
		});
	}

	@Provide
	Arbitrary<List<Line>> lineLists() {
		return lines().list().ofMinSize(1).ofMaxSize(30);
	}

	@Provide
	Arbitrary<Optional<Percentage>> withholdings() {
		return Arbitraries.of(Optional.empty(), Optional.of(Percentage.of(7)), Optional.of(Percentage.of(15)),
				Optional.of(Percentage.of(19)));
	}

	private static Line line(String quantity, String price, Percentage vat) {
		return new Line(new BigDecimal(quantity), Money.euros(price), Percentage.ZERO, vat, Percentage.ZERO);
	}

}
