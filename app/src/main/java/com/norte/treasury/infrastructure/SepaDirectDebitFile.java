package com.norte.treasury.infrastructure;

import java.io.ByteArrayOutputStream;
import java.text.Normalizer;
import java.time.temporal.ChronoUnit;

import com.norte.shared.domain.Money;
import com.norte.treasury.application.DirectDebitFile;
import com.norte.treasury.application.DirectDebitFile.Batch;
import com.norte.treasury.application.DirectDebitFile.Debit;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

import org.springframework.stereotype.Component;

/** Adeudo directo SEPA básico (CORE) en ISO 20022 {@code pain.008.001.02}, el que admiten los bancos españoles. */
@Component
class SepaDirectDebitFile implements DirectDebitFile {

	private static final String NAMESPACE = "urn:iso:std:iso:20022:tech:xsd:pain.008.001.02";

	@Override
	public byte[] write(Batch batch) {
		var out = new ByteArrayOutputStream();
		try {
			XMLStreamWriter xml = XMLOutputFactory.newFactory().createXMLStreamWriter(out, "UTF-8");
			String count = String.valueOf(batch.debits().size());
			String sum = amount(batch.debits().stream().map(Debit::amount).reduce(Money.zero(Money.EUR), Money::plus));
			xml.writeStartDocument("UTF-8", "1.0");
			xml.writeStartElement("Document");
			xml.writeDefaultNamespace(NAMESPACE);
			xml.writeStartElement("CstmrDrctDbtInitn");

			xml.writeStartElement("GrpHdr");
			text(xml, "MsgId", batch.messageId());
			text(xml, "CreDtTm", batch.createdAt().truncatedTo(ChronoUnit.SECONDS).toString().replace("Z", ""));
			text(xml, "NbOfTxs", count);
			text(xml, "CtrlSum", sum);
			xml.writeStartElement("InitgPty");
			text(xml, "Nm", sepa(batch.creditorName(), 70));
			nested(xml, batch.creditorId().value(), "Id", "OrgId", "Othr", "Id");
			xml.writeEndElement();
			xml.writeEndElement();

			xml.writeStartElement("PmtInf");
			text(xml, "PmtInfId", batch.messageId());
			text(xml, "PmtMtd", "DD");
			text(xml, "BtchBookg", "true");
			text(xml, "NbOfTxs", count);
			text(xml, "CtrlSum", sum);
			xml.writeStartElement("PmtTpInf");
			nested(xml, "SEPA", "SvcLvl", "Cd");
			nested(xml, "CORE", "LclInstrm", "Cd");
			// Desde 2016 el primer cargo de un mandato también puede ir como recurrente.
			text(xml, "SeqTp", "RCUR");
			xml.writeEndElement();
			text(xml, "ReqdColltnDt", batch.chargeDate().toString());
			nested(xml, sepa(batch.creditorName(), 70), "Cdtr", "Nm");
			nested(xml, batch.creditorIban().value(), "CdtrAcct", "Id", "IBAN");
			agent(xml, "CdtrAgt", batch.creditorBic());
			text(xml, "ChrgBr", "SLEV");
			xml.writeStartElement("CdtrSchmeId");
			xml.writeStartElement("Id");
			xml.writeStartElement("PrvtId");
			xml.writeStartElement("Othr");
			text(xml, "Id", batch.creditorId().value());
			nested(xml, "SEPA", "SchmeNm", "Prtry");
			xml.writeEndElement();
			xml.writeEndElement();
			xml.writeEndElement();
			xml.writeEndElement();
			for (Debit debit : batch.debits()) {
				debit(xml, debit);
			}
			xml.writeEndElement();

			xml.writeEndElement();
			xml.writeEndElement();
			xml.writeEndDocument();
			xml.close();
			return out.toByteArray();
		}
		catch (XMLStreamException ex) {
			throw new IllegalStateException("Cannot write the direct debit file", ex);
		}
	}

	private static void debit(XMLStreamWriter xml, Debit debit) throws XMLStreamException {
		xml.writeStartElement("DrctDbtTxInf");
		nested(xml, sepa(debit.endToEndId(), 35), "PmtId", "EndToEndId");
		xml.writeStartElement("InstdAmt");
		xml.writeAttribute("Ccy", "EUR");
		xml.writeCharacters(amount(debit.amount()));
		xml.writeEndElement();
		xml.writeStartElement("DrctDbtTx");
		xml.writeStartElement("MndtRltdInf");
		text(xml, "MndtId", sepa(debit.mandateReference(), 35));
		text(xml, "DtOfSgntr", debit.mandateSignedOn().toString());
		xml.writeEndElement();
		xml.writeEndElement();
		agent(xml, "DbtrAgt", null);
		nested(xml, sepa(debit.debtorName(), 70), "Dbtr", "Nm");
		nested(xml, debit.debtorIban().value(), "DbtrAcct", "Id", "IBAN");
		nested(xml, sepa(debit.concept(), 140), "RmtInf", "Ustrd");
		xml.writeEndElement();
	}

	/** El BIC no hace falta dentro de la zona SEPA: el banco lo saca del IBAN. */
	private static void agent(XMLStreamWriter xml, String element, String bic) throws XMLStreamException {
		if (bic == null) {
			nested(xml, "NOTPROVIDED", element, "FinInstnId", "Othr", "Id");
		}
		else {
			nested(xml, bic, element, "FinInstnId", "BIC");
		}
	}

	private static void nested(XMLStreamWriter xml, String value, String... path) throws XMLStreamException {
		for (int i = 0; i < path.length - 1; i++) {
			xml.writeStartElement(path[i]);
		}
		text(xml, path[path.length - 1], value);
		for (int i = 0; i < path.length - 1; i++) {
			xml.writeEndElement();
		}
	}

	private static void text(XMLStreamWriter xml, String element, String value) throws XMLStreamException {
		xml.writeStartElement(element);
		xml.writeCharacters(value);
		xml.writeEndElement();
	}

	private static String amount(Money money) {
		return money.amount().setScale(2).toPlainString();
	}

	/** SEPA solo garantiza letras sin tilde, cifras y unos pocos signos. */
	static String sepa(String value, int max) {
		String plain = Normalizer.normalize(value, Normalizer.Form.NFD)
			.replaceAll("\\p{M}", "")
			.replace("&", "+")
			.replaceAll("[^A-Za-z0-9/\\-?:().,'+ ]", " ")
			.replaceAll("\\s+", " ")
			.strip();
		return plain.length() > max ? plain.substring(0, max).strip() : plain;
	}

}
