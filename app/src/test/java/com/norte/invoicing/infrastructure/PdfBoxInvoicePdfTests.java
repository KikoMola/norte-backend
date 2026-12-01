package com.norte.invoicing.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.norte.invoicing.application.InvoicePdf.Document;
import com.norte.invoicing.application.InvoicePdf.Party;
import com.norte.invoicing.domain.InvoiceCalculator.TaxLine;
import com.norte.invoicing.domain.InvoiceLine.LineData;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/** PDF de la factura (paso 1.16). */
class PdfBoxInvoicePdfTests {

	private final PdfBoxInvoicePdf pdf = new PdfBoxInvoicePdf();

	@Test
	void rendersAReadablePdfInSpanishWithTheTotals() throws Exception {
		byte[] bytes = pdf.render(document(List.of(line("Azulejo 20×20 cerámico, caja de 1,44 m²"))));

		try (var document = Loader.loadPDF(bytes)) {
			String text = new PDFTextStripper().getText(document);
			assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Factura F2026-00001");
			assertThat(text).contains("F2026-00001", "Cerámicas del Turia S.L.", "Distribuciones Ebro S.A.",
					"Azulejo 20×20 cerámico", "IVA 21 %", "121,00 €", "Vencimiento 30/12/2026");
		}
	}

	@Test
	void characterOutsideTheStandardFontsDoNotBreakItAndLongInvoicesGoOnNewPages() throws Exception {
		List<LineData> lines = Collections.nCopies(80, line("Revisión ✓ con emoji 🚚 y una descripción larga que "
				+ "ocupa más de un renglón en la columna de la descripción de la tabla de líneas"));

		try (var document = Loader.loadPDF(pdf.render(document(lines)))) {
			assertThat(document.getNumberOfPages()).isGreaterThan(1);
			assertThat(new PDFTextStripper().getText(document)).contains("Revisión ? con emoji ? y");
		}
	}

	private static Document document(List<LineData> lines) {
		return new Document("F2026-00001", LocalDate.of(2026, 11, 30),
				new Party("Cerámicas del Turia S.L.", "B46218734", List.of("Calle Mayor 1", "46001 Valencia"),
						Optional.of("facturas@turia.test")),
				new Party("Distribuciones Ebro S.A.", "A50000003", List.of("Paseo Echegaray 3", "50001 Zaragoza"),
						Optional.empty()),
				lines, Map.of("unit", "ud."),
				List.of(new TaxLine(TaxLine.Kind.VAT, Percentage.of(21), Money.euros("100"), Money.euros("21"))),
				Money.euros("100"), Money.euros("121"), Optional.of("Transferencia a 30 días"),
				List.of(new Due(LocalDate.of(2026, 12, 30), Money.euros("121"))), Optional.of("Gracias."),
				"a".repeat(64));
	}

	private static LineData line(String description) {
		return new LineData(UUID.randomUUID(), description, BigDecimal.ONE, "unit", Money.euros("100"),
				Percentage.ZERO, UUID.randomUUID(), Percentage.of(21), Percentage.ZERO, Money.euros("100"));
	}

}
