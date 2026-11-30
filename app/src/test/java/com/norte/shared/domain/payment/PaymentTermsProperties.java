package com.norte.shared.domain.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import com.norte.shared.domain.payment.PaymentTerms.Installment;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Vencimientos de una forma de pago (paso 1.12). */
class PaymentTermsProperties {

	private static final LocalDate ISSUED = LocalDate.of(2026, 11, 30);

	@Property
	void installmentsAlwaysAddUpToTheTotalToTheCent(@ForAll("terms") PaymentTerms terms, @ForAll("totals") Money total) {
		List<Due> dues = terms.schedule(ISSUED, total);

		Money sum = dues.stream().map(Due::amount).reduce(Money.zero(Money.EUR), Money::plus);
		assertThat(sum).isEqualTo(total);
		assertThat(dues).allSatisfy(due -> assertThat(due.amount().isRounded()).isTrue());
		assertThat(dues).hasSameSizeAs(terms.installments());
	}

	@Property
	void eachInstallmentIsWithinACentPerInstallmentOfItsExactShare(@ForAll("terms") PaymentTerms terms,
			@ForAll("totals") Money total) {
		List<Due> dues = terms.schedule(ISSUED, total);
		BigDecimal tolerance = new BigDecimal("0.01").multiply(BigDecimal.valueOf(terms.installments().size()));

		for (int i = 0; i < dues.size(); i++) {
			BigDecimal exact = total.amount().multiply(terms.installments().get(i).percentage()).movePointLeft(2);
			assertThat(dues.get(i).amount().amount().subtract(exact).abs()).isLessThanOrEqualTo(tolerance);
		}
	}

	@Example
	void thirtySixtySplitsAnOddTotalAndTheLastOneTakesTheRemainder() {
		var terms = new PaymentTerms(List.of(new Installment(30, new BigDecimal("50")),
				new Installment(60, new BigDecimal("50"))));

		List<Due> dues = terms.schedule(ISSUED, Money.euros("100.01"));

		assertThat(dues).containsExactly(new Due(LocalDate.of(2026, 12, 30), Money.euros("50.01")),
				new Due(LocalDate.of(2027, 1, 29), Money.euros("50.00")));
	}

	@Example
	void cashIsDueOnTheIssueDate() {
		assertThat(PaymentTerms.single(0).schedule(ISSUED, Money.euros("12.10")))
			.containsExactly(new Due(ISSUED, Money.euros("12.10")));
	}

	@Example
	void rejectsTermsThatDoNotAddUpToAHundredOrGoBackwards() {
		assertThatThrownBy(() -> new PaymentTerms(List.of(new Installment(30, new BigDecimal("60")))))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new PaymentTerms(List.of(new Installment(60, new BigDecimal("50")),
				new Installment(30, new BigDecimal("50")))))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new Installment(30, new BigDecimal("33.333")))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> PaymentTerms.single(0).schedule(ISSUED, Money.euros("1.005")))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Provide
	Arbitrary<Money> totals() {
		return Arbitraries.longs().between(0, 10_000_000_00L).map(cents -> Money.euros(BigDecimal.valueOf(cents, 2).toPlainString()));
	}

	/** De 1 a 12 vencimientos a días crecientes con porcentajes de 2 decimales que suman exactamente 100. */
	@Provide
	Arbitrary<PaymentTerms> terms() {
		return Arbitraries.integers().between(1, PaymentTerms.MAX_INSTALLMENTS).flatMap(count -> {
			Arbitrary<List<Integer>> cuts = Arbitraries.integers()
				.between(1, 9_999)
				.set()
				.ofSize(count - 1)
				.map(set -> set.stream().sorted().toList());
			Arbitrary<List<Integer>> days = Arbitraries.integers()
				.between(0, PaymentTerms.MAX_DAYS)
				.set()
				.ofSize(count)
				.map(set -> set.stream().sorted().toList());
			return Combinators.combine(cuts, days).as((points, dayList) -> {
				var installments = new ArrayList<Installment>();
				int previous = 0;
				for (int i = 0; i < count; i++) {
					int next = i < points.size() ? points.get(i) : 10_000;
					installments.add(new Installment(dayList.get(i), BigDecimal.valueOf(next - previous, 2)));
					previous = next;
				}
				return new PaymentTerms(installments);
			});
		});
	}

}
