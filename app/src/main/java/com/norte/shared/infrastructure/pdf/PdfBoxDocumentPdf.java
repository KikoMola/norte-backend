package com.norte.shared.infrastructure.pdf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.norte.shared.application.documents.DocumentPdf;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import com.norte.shared.domain.pricing.DocumentCalculator.TaxLine;
import com.norte.shared.domain.pricing.LineData;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import org.springframework.stereotype.Component;

/**
 * PDF de los documentos con Apache PDFBox (paso 1.16): A4, Helvetica, en español. Lo pinta todo a partir del documento ya
 * decidido; las líneas largas se parten y, si no caben, la tabla sigue en otra página con su cabecera.
 */
@Component
class PdfBoxDocumentPdf implements DocumentPdf {

	private static final Locale SPANISH = Locale.forLanguageTag("es-ES");

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy", SPANISH);

	private static final float MARGIN = 50;

	private static final float WIDTH = PDRectangle.A4.getWidth() - 2 * MARGIN;

	/** Columnas de la tabla: descripción, cantidad, precio, descuento, IVA e importe (bordes derechos salvo la 1.ª). */
	private static final float[] COLUMNS = { MARGIN, MARGIN + 300, MARGIN + 370, MARGIN + 410, MARGIN + 445,
			MARGIN + WIDTH };

	private final PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

	private final PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

	@Override
	public byte[] render(Document document) {
		try (var pdf = new PDDocument(); var out = new ByteArrayOutputStream()) {
			PDDocumentInformation info = pdf.getDocumentInformation();
			info.setTitle(sentence(document.title()) + " " + document.number());
			info.setAuthor(document.issuer().name());
			info.setCreator("Norte");
			new Writer(pdf, document).write();
			pdf.save(out);
			return out.toByteArray();
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not render the PDF of " + document.number(), ex);
		}
	}

	/** Estado del pintado: página y posición actuales. */
	private final class Writer {

		private final PDDocument pdf;

		private final Document document;

		private PDPageContentStream content;

		private float y;

		Writer(PDDocument pdf, Document document) {
			this.pdf = pdf;
			this.document = document;
		}

		void write() throws IOException {
			newPage();
			header();
			parties();
			linesTable();
			if (document.priced()) {
				taxes();
			}
			payment();
			notes();
			content.close();
		}

		private void header() throws IOException {
			text(bold, 14, MARGIN, y, document.issuer().name());
			text(bold, 18, right(document.title(), bold, 18, MARGIN + WIDTH), y, document.title());
			y -= 16;
			text(regular, 9, MARGIN, y, "NIF " + document.issuer().taxId());
			String number = "N.º " + document.number();
			text(regular, 10, right(number, regular, 10, MARGIN + WIDTH), y, number);
			float factsTop = y - 14;
			for (int i = 0; i < document.facts().size(); i++) {
				String fact = document.facts().get(i);
				text(regular, 10, right(fact, regular, 10, MARGIN + WIDTH), factsTop - 13 * i, fact);
			}
			y -= 12;
			for (String line : document.issuer().addressLines()) {
				text(regular, 9, MARGIN, y, line);
				y -= 11;
			}
			document.issuer().email().ifPresent(email -> {
				text(regular, 9, MARGIN, y, email);
				y -= 11;
			});
			y = Math.min(y, factsTop - 13 * document.facts().size()) - 14;
		}

		private void parties() throws IOException {
			text(bold, 9, MARGIN, y, document.partyLabel());
			y -= 13;
			text(bold, 11, MARGIN, y, document.party().name());
			y -= 13;
			text(regular, 9, MARGIN, y, "NIF " + document.party().taxId());
			y -= 11;
			for (String line : document.party().addressLines()) {
				text(regular, 9, MARGIN, y, line);
				y -= 11;
			}
			y -= 16;
		}

		private void linesTable() throws IOException {
			tableHeader();
			for (LineData line : document.lines()) {
				List<String> description = wrap(line.description(), regular, 9, COLUMNS[1] - COLUMNS[0] - 8);
				float height = description.size() * 11 + 6;
				if (y - height < MARGIN + 40) {
					content.close();
					newPage();
					tableHeader();
				}
				float top = y;
				for (String part : description) {
					text(regular, 9, COLUMNS[0], y, part);
					y -= 11;
				}
				String unit = UNIT_LABELS.getOrDefault(line.unit(), line.unit());
				cell(number(line.quantity()) + " " + unit, document.priced() ? 1 : 5, top);
				if (!document.priced()) {
					y -= 6;
					continue;
				}
				cell(money(line.unitPrice(), 4), 2, top);
				cell(line.discount().isZero() ? "" : percent(line.discount()), 3, top);
				cell(percent(line.vatRate()), 4, top);
				cell(money(line.base(), 2), 5, top);
				y -= 6;
			}
			rule();
			y -= 14;
		}

		private void tableHeader() throws IOException {
			text(bold, 8, COLUMNS[0], y, "DESCRIPCIÓN");
			if (document.priced()) {
				String[] titles = { "CANTIDAD", "PRECIO", "DTO.", "IVA", "IMPORTE" };
				for (int i = 0; i < titles.length; i++) {
					text(bold, 8, right(titles[i], bold, 8, COLUMNS[i + 1]), y, titles[i]);
				}
			}
			else {
				text(bold, 8, right("CANTIDAD", bold, 8, COLUMNS[5]), y, "CANTIDAD");
			}
			y -= 6;
			rule();
			y -= 12;
		}

		private void taxes() throws IOException {
			float labels = MARGIN + 280;
			for (TaxLine tax : document.taxes()) {
				String label = switch (tax.kind()) {
					case VAT -> "IVA " + percent(tax.rate()) + " s/ " + money(tax.base(), 2);
					case SURCHARGE -> "Recargo de equivalencia " + percent(tax.rate());
					case WITHHOLDING -> "Retención IRPF " + percent(tax.rate());
				};
				Money amount = tax.kind() == TaxLine.Kind.WITHHOLDING ? tax.amount().negate() : tax.amount();
				row(labels, label, money(amount, 2), regular);
			}
			row(labels, "Base imponible", money(document.base(), 2), regular);
			y -= 4;
			row(labels, "TOTAL", money(document.total(), 2), bold);
			y -= 14;
		}

		private void payment() throws IOException {
			if (document.paymentMethod().isEmpty() && document.dues().isEmpty()) {
				return;
			}
			ensureRoom(30 + 11 * document.dues().size());
			text(bold, 9, MARGIN, y, "FORMA DE PAGO");
			y -= 12;
			document.paymentMethod().ifPresent(method -> {
				text(regular, 9, MARGIN, y, method);
				y -= 11;
			});
			for (Due due : document.dues()) {
				text(regular, 9, MARGIN, y, "Vencimiento " + DATE.format(due.date()) + ": " + money(due.amount(), 2));
				y -= 11;
			}
			y -= 10;
		}

		private void notes() throws IOException {
			if (document.notes().isEmpty()) {
				return;
			}
			List<String> lines = wrap(document.notes().get(), regular, 9, WIDTH);
			ensureRoom(14 + 11 * lines.size());
			text(bold, 9, MARGIN, y, "OBSERVACIONES");
			y -= 12;
			for (String line : lines) {
				text(regular, 9, MARGIN, y, line);
				y -= 11;
			}
		}

		private void newPage() throws IOException {
			var page = new PDPage(PDRectangle.A4);
			pdf.addPage(page);
			content = new PDPageContentStream(pdf, page);
			y = PDRectangle.A4.getHeight() - MARGIN;
			document.footnote().ifPresent(footnote -> text(regular, 7, MARGIN, MARGIN - 20, footnote));
			String pageLabel = document.number() + " · página " + pdf.getNumberOfPages();
			text(regular, 7, right(pageLabel, regular, 7, MARGIN + WIDTH), MARGIN - 20, pageLabel);
		}

		private void ensureRoom(float height) throws IOException {
			if (y - height < MARGIN) {
				content.close();
				newPage();
			}
		}

		private void row(float labelX, String label, String amount, PDType1Font font) throws IOException {
			ensureRoom(14);
			text(font, 10, labelX, y, label);
			text(font, 10, right(amount, font, 10, MARGIN + WIDTH), y, amount);
			y -= 14;
		}

		private void cell(String value, int column, float top) throws IOException {
			text(regular, 9, right(value, regular, 9, COLUMNS[column]), top, value);
		}

		private void rule() throws IOException {
			content.setLineWidth(0.5f);
			content.moveTo(MARGIN, y);
			content.lineTo(MARGIN + WIDTH, y);
			content.stroke();
		}

		private void text(PDType1Font font, float size, float x, float at, String value) {
			try {
				content.beginText();
				content.setFont(font, size);
				content.newLineAtOffset(x, at);
				content.showText(safe(value, font));
				content.endText();
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}

	}

	/** Parte un texto en renglones que quepan en {@code width}, respetando los saltos de línea. */
	private List<String> wrap(String value, PDType1Font font, float size, float width) {
		var lines = new ArrayList<String>();
		for (String paragraph : value.split("\\R")) {
			var line = new StringBuilder();
			for (String word : paragraph.split(" ")) {
				String candidate = line.isEmpty() ? word : line + " " + word;
				if (width(candidate, font, size) <= width || line.isEmpty()) {
					line.setLength(0);
					line.append(candidate);
				}
				else {
					lines.add(line.toString());
					line.setLength(0);
					line.append(word);
				}
			}
			lines.add(line.toString());
		}
		return lines;
	}

	private float right(String value, PDType1Font font, float size, float edge) {
		return edge - width(value, font, size);
	}

	private float width(String value, PDType1Font font, float size) {
		try {
			return font.getStringWidth(safe(value, font)) / 1000 * size;
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** Las fuentes estándar usan WinAnsi: tildes, ñ y € sí; lo que no puedan pintar se cambia por «?». */
	private static String safe(String value, PDType1Font font) {
		var out = new StringBuilder(value.length());
		value.codePoints().forEach(codePoint -> {
			String character = new String(Character.toChars(codePoint));
			try {
				font.encode(character);
				out.append(character);
			}
			catch (IllegalArgumentException | IOException ex) {
				out.append('?');
			}
		});
		return out.toString();
	}

	/** «FACTURA» → «Factura». */
	private static String sentence(String title) {
		return title.substring(0, 1) + title.substring(1).toLowerCase(SPANISH);
	}

	private static String money(Money money, int maxDecimals) {
		NumberFormat format = NumberFormat.getNumberInstance(SPANISH);
		format.setMinimumFractionDigits(2);
		format.setMaximumFractionDigits(maxDecimals);
		return format.format(money.amount()) + " €";
	}

	private static String number(BigDecimal value) {
		NumberFormat format = NumberFormat.getNumberInstance(SPANISH);
		format.setMaximumFractionDigits(4);
		return format.format(value);
	}

	private static String percent(Percentage percentage) {
		return number(percentage.value()) + " %";
	}

}
