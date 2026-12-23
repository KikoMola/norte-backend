package com.norte.accounting.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.norte.accounting.domain.JournalEntry.Source;
import com.norte.shared.application.documents.PostedInvoices.PostedInvoice;
import com.norte.shared.application.documents.PostedInvoices.Settlement;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.payment.PaymentMethod.Means;
import com.norte.shared.domain.pricing.DocumentCalculator.TaxLine;
import com.norte.shared.domain.pricing.LineData;
import org.junit.jupiter.api.Test;

/** Qué cuentas mueve cada factura y cada cobro (paso 5.2). */
class PostingRulesTests {

	private static final UUID GOODS = UUID.randomUUID();

	@Test
	void aSaleSplitsGoodsAndServicesAndTheTaxes() {
		Map<String, Money> amounts = PostingRules.invoice(Source.Kind.INVOICE,
				invoice("106", List.of(line(GOODS, "60"), line(null, "40")), vat("21"), withholding("15")),
				Set.of(GOODS));

		assertThat(amounts).containsExactlyInAnyOrderEntriesOf(Map.of("430", Money.euros("106"), "700",
				Money.euros("-60"), "705", Money.euros("-40"), "477", Money.euros("-21"), "473", Money.euros("15")));
	}

	@Test
	void aPurchaseGoesTheOtherWay() {
		Map<String, Money> amounts = PostingRules.invoice(Source.Kind.SUPPLIER_INVOICE,
				invoice("106", List.of(line(GOODS, "60"), line(null, "40")), vat("21"), withholding("15")),
				Set.of(GOODS));

		assertThat(amounts).containsExactlyInAnyOrderEntriesOf(Map.of("400", Money.euros("-106"), "600",
				Money.euros("60"), "629", Money.euros("40"), "472", Money.euros("21"), "4751", Money.euros("-15")));
	}

	@Test
	void aCorrectiveInvoiceEndsUpOnTheOtherSide() {
		Map<String, Money> amounts = PostingRules.invoice(Source.Kind.INVOICE,
				invoice("-121", List.of(line(null, "-100")), vat("-21")), Set.of());

		assertThat(amounts).containsEntry("430", Money.euros("-121")).containsEntry("705", Money.euros("100"));
	}

	@Test
	void cashGoesThroughTheCashAccountAndTheRestThroughTheBank() {
		assertThat(PostingRules.settlement(Source.Kind.INVOICE, settlement(Means.CASH)))
			.containsEntry("570", Money.euros("10"))
			.containsEntry("430", Money.euros("-10"));
		assertThat(PostingRules.settlement(Source.Kind.SUPPLIER_INVOICE, settlement(null)))
			.containsEntry("400", Money.euros("10"))
			.containsEntry("572", Money.euros("-10"));
	}

	private static Settlement settlement(Means means) {
		return new Settlement(UUID.randomUUID(), LocalDate.of(2026, 1, 1), Money.euros("10"), means);
	}

	private static TaxLine vat(String amount) {
		return new TaxLine(TaxLine.Kind.VAT, Percentage.of("21"), Money.euros("100"), Money.euros(amount));
	}

	private static TaxLine withholding(String amount) {
		return new TaxLine(TaxLine.Kind.WITHHOLDING, Percentage.of("15"), Money.euros("100"), Money.euros(amount));
	}

	private static LineData line(UUID productId, String base) {
		return new LineData(productId, "Línea", BigDecimal.ONE, "unit", Money.euros(base), Percentage.ZERO,
				UUID.randomUUID(), Percentage.of("21"), Percentage.ZERO, Money.euros(base));
	}

	private static PostedInvoice invoice(String total, List<LineData> lines, TaxLine... taxes) {
		return new PostedInvoice(UUID.randomUUID(), "F2026-0001", "F2026-0001", UUID.randomUUID(), "Turia",
				LocalDate.of(2026, 1, 1), lines, List.of(taxes), Money.euros(total), List.of(), List.of(),
				Means.TRANSFER);
	}

}
