package com.norte.shared.application.documents;

import java.net.URI;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.norte.shared.application.documents.DocumentPdf.Document;
import com.norte.shared.application.files.FilePath;
import com.norte.shared.application.files.FileStorage;
import com.norte.shared.application.mail.Mail;
import com.norte.shared.application.mail.Mailer;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Email;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.settings.CompanySettings;

import org.springframework.stereotype.Service;

/**
 * Descarga y envío por correo de los documentos que no son facturas (paso 3.3). Su PDF se pinta cada vez con los datos
 * actuales: solo el de una factura emitida se guarda y no cambia (paso 1.16).
 */
@Service
public class DocumentDelivery {

	private final DocumentPdf pdf;

	private final FileStorage files;

	private final Mailer mailer;

	private final CompanySettingsService settings;

	private final Clock clock;

	DocumentDelivery(DocumentPdf pdf, FileStorage files, Mailer mailer, CompanySettingsService settings, Clock clock) {
		this.pdf = pdf;
		this.files = files;
		this.mailer = mailer;
		this.settings = settings;
		this.clock = clock;
	}

	/** Pinta el PDF y devuelve su enlace de descarga, firmado y de corta duración. */
	public Link link(Document document) {
		return link(document.number() + ".pdf", pdf.render(document), "application/pdf");
	}

	/** Deja un fichero para descargar: un PDF o el XML de una remesa. */
	public Link link(String filename, byte[] content, String contentType) {
		FilePath path = FilePath.of("documents", filename.toLowerCase(Locale.ROOT));
		files.put(path, content, contentType);
		return new Link(files.signedUrl(path, FileStorage.DEFAULT_URL_VALIDITY, filename),
				clock.instant().plus(FileStorage.DEFAULT_URL_VALIDITY));
	}

	/**
	 * Envía el documento en PDF con la plantilla {@code document}, desde el nombre de la empresa y con respuesta a su
	 * correo.
	 * @param kind clave de los textos: {@code mail.document.<kind>.subject}
	 * @param to otra dirección; {@code null} para la del destinatario
	 * @param until fecha que se destaca (validez de un presupuesto, entrega de un pedido), o {@code null}
	 * @return a quién se ha enviado
	 */
	public String send(String kind, Document document, LocalDate date, LocalDate until, String to, String message) {
		var check = new Violations();
		String address = to != null && !to.isBlank() ? check.email("to", to) : document.party().email().orElse(null);
		if (address == null && check.isEmpty()) {
			check.add("to", "invoice.email.missing", "El destinatario no tiene correo: escribe a quién enviarlo.");
		}
		String text = check.optional("message", message, 1000);
		check.throwIfAny();

		CompanySettings.Details company = settings.current().details();
		Locale locale = Locale.forLanguageTag(company.language());
		String sender = Optional.ofNullable(company.tradeName()).orElse(company.legalName());
		var variables = new HashMap<String, Object>();
		variables.put("kind", kind);
		variables.put("partyName", document.party().name());
		variables.put("number", document.number());
		variables.put("date", longDate(date, locale));
		variables.put("total", money(document.total(), locale));
		variables.put("senderName", sender);
		if (until != null) {
			variables.put("until", longDate(until, locale));
		}
		if (text != null) {
			variables.put("message", text);
		}
		mailer.send(new Mail(Email.of(address), "document", locale, variables, sender,
				Optional.ofNullable(company.email()).map(Email::of),
				List.of(new Mail.Attachment(document.number() + ".pdf", "application/pdf", pdf.render(document)))));
		return address;
	}

	private static String longDate(LocalDate date, Locale locale) {
		return date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale));
	}

	private static String money(Money money, Locale locale) {
		NumberFormat format = NumberFormat.getCurrencyInstance(locale);
		format.setCurrency(money.currency());
		return format.format(money.amount());
	}

	/** Enlace de descarga firmado y cuándo caduca. */
	public record Link(URI url, Instant expiresAt) {
	}

}
