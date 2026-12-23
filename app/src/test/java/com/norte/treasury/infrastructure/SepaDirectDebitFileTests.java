package com.norte.treasury.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.norte.shared.domain.Iban;
import com.norte.shared.domain.Money;
import com.norte.treasury.application.DirectDebitFile;
import com.norte.treasury.domain.CreditorId;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/** El XML de una remesa (paso 4.4). */
class SepaDirectDebitFileTests {

	@Test
	void writesTotalsCreditorAndEachDebit() throws Exception {
		byte[] xml = new SepaDirectDebitFile().write(new DirectDebitFile.Batch("RM2026-00001",
				Instant.parse("2026-12-01T10:15:30.5Z"), LocalDate.of(2026, 12, 9), "Azulejos & Más, S.L.",
				CreditorId.of("DE98ZZZ09999999999"), Iban.of("ES9121000418450200051332"), null,
				List.of(debit("F2026-0001", "121"), debit("F2026-0002", "30.5"))));

		var factory = DocumentBuilderFactory.newInstance();
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		Document document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
		assertThat(document.getDocumentElement().getAttribute("xmlns"))
			.isEqualTo("urn:iso:std:iso:20022:tech:xsd:pain.008.001.02");
		assertThat(text(document, "CreDtTm", 0)).isEqualTo("2026-12-01T10:15:30");
		assertThat(text(document, "NbOfTxs", 0)).isEqualTo("2");
		assertThat(text(document, "CtrlSum", 1)).isEqualTo("151.50");
		assertThat(text(document, "Nm", 0)).isEqualTo("Azulejos + Mas, S.L.");
		assertThat(document.getElementsByTagName("DrctDbtTxInf").getLength()).isEqualTo(2);
		assertThat(text(document, "InstdAmt", 1)).isEqualTo("30.50");
		assertThat(text(document, "MndtId", 0)).isEqualTo("M-1");
	}

	@Test
	void textsAreCutToTheirLimit() {
		assertThat(SepaDirectDebitFile.sepa("Ñandú «uno»", 5)).isEqualTo("Nandu");
	}

	private static DirectDebitFile.Debit debit(String number, String amount) {
		return new DirectDebitFile.Debit(number, Money.euros(amount), "M-1", LocalDate.of(2026, 1, 2), "Peñíscola S.A.",
				Iban.of("ES7921000813610123456789"), "Factura " + number);
	}

	private static String text(Document document, String tag, int index) {
		return document.getElementsByTagName(tag).item(index).getTextContent();
	}

}
