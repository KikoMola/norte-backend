package com.norte.invoicing.application;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.norte.invoicing.domain.InvoiceCalculator.TaxLine;
import com.norte.invoicing.domain.InvoiceLine.LineData;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.PaymentTerms.Due;

/** PDF de una factura emitida (paso 1.16). Lo implementa la infraestructura; aquí solo se dice qué lleva. */
public interface InvoicePdf {

	byte[] render(Document document);

	/**
	 * Todo lo que se pinta, ya decidido: el PDF no consulta nada.
	 * @param lines líneas con sus porcentajes congelados
	 * @param unitLabels nombre legible de cada unidad ({@code hour} → «hora»)
	 */
	record Document(String number, LocalDate issueDate, Party seller, Party customer, List<LineData> lines,
			java.util.Map<String, String> unitLabels, List<TaxLine> taxes, Money base, Money total,
			Optional<String> paymentMethod, List<Due> dues, Optional<String> notes, String hash) {
	}

	/** Emisor o cliente tal como aparecen en la factura. */
	record Party(String name, String taxId, List<String> addressLines, Optional<String> email) {
	}

}
