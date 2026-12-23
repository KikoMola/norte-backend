package com.norte.accounting.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.norte.accounting.domain.ChartOfAccounts;
import com.norte.accounting.domain.JournalEntry.Source;
import com.norte.shared.application.documents.PostedInvoices.PostedInvoice;
import com.norte.shared.application.documents.PostedInvoices.Settlement;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.PaymentMethod.Means;
import com.norte.shared.domain.pricing.DocumentCalculator.TaxLine;
import com.norte.shared.domain.pricing.LineData;

/**
 * Qué cuentas mueve cada cosa (paso 5.2). Los importes llevan signo: positivo al debe, negativo al haber. Función pura.
 */
final class PostingRules {

	private PostingRules() {
	}

	/**
	 * Una factura. La venta de un producto físico va a la 700 y lo demás a la 705; la compra, a la 600 y a la 629.
	 * @param stocked los productos de sus líneas que son físicos
	 */
	static Map<String, Money> invoice(Source.Kind kind, PostedInvoice invoice, Set<UUID> stocked) {
		boolean sale = kind == Source.Kind.INVOICE;
		var amounts = new LinkedHashMap<String, Money>();
		add(amounts, sale ? ChartOfAccounts.CUSTOMERS : ChartOfAccounts.SUPPLIERS,
				sale ? invoice.total() : invoice.total().negate());
		for (LineData line : invoice.lines()) {
			boolean goods = line.productId() != null && stocked.contains(line.productId());
			if (sale) {
				add(amounts, goods ? ChartOfAccounts.SALES : ChartOfAccounts.SERVICES, line.base().negate());
			}
			else {
				add(amounts, goods ? ChartOfAccounts.PURCHASES : ChartOfAccounts.OTHER_SERVICES, line.base());
			}
		}
		for (TaxLine tax : invoice.taxes()) {
			switch (tax.kind()) {
				// El recargo que cobramos se ingresa con el IVA.
				case VAT, SURCHARGE -> add(amounts, sale ? ChartOfAccounts.OUTPUT_VAT : ChartOfAccounts.INPUT_VAT,
						sale ? tax.amount().negate() : tax.amount());
				case WITHHOLDING -> add(amounts, sale ? ChartOfAccounts.WITHHELD_TO_US : ChartOfAccounts.WITHHELD_BY_US,
						sale ? tax.amount() : tax.amount().negate());
			}
		}
		amounts.values().removeIf(Money::isZero);
		return amounts;
	}

	/** Un cobro o un pago: en efectivo, por caja; lo demás, por el banco. */
	static Map<String, Money> settlement(Source.Kind kind, Settlement settlement) {
		String money = settlement.means() == Means.CASH ? ChartOfAccounts.CASH : ChartOfAccounts.BANKS;
		var amounts = new LinkedHashMap<String, Money>();
		if (kind == Source.Kind.INVOICE) {
			add(amounts, money, settlement.amount());
			add(amounts, ChartOfAccounts.CUSTOMERS, settlement.amount().negate());
		}
		else {
			add(amounts, ChartOfAccounts.SUPPLIERS, settlement.amount());
			add(amounts, money, settlement.amount().negate());
		}
		return amounts;
	}

	private static void add(Map<String, Money> amounts, String code, Money amount) {
		amounts.merge(code, amount, Money::plus);
	}

}
