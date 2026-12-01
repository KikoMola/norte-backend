package com.norte.invoicing.application;

import java.net.URI;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.norte.invoicing.domain.Invoice;
import com.norte.invoicing.domain.InvoiceEvent;
import com.norte.invoicing.domain.InvoiceRepository;
import com.norte.shared.application.files.FilePath;
import com.norte.shared.application.files.FileStorage;
import com.norte.shared.application.mail.Mail;
import com.norte.shared.application.mail.Mailer;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Email;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import com.norte.shared.domain.settings.CompanySettings;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * PDF y envío por correo de las facturas emitidas (paso 1.16). El PDF se generó al emitir y es siempre el mismo: se
 * descarga con una URL firmada y se adjunta tal cual al correo.
 */
@Service
public class InvoiceDelivery {

	private final InvoiceService invoices;

	private final InvoiceRepository repository;

	private final FileStorage files;

	private final Mailer mailer;

	private final CompanySettingsService settings;

	private final Clock clock;

	InvoiceDelivery(InvoiceService invoices, InvoiceRepository repository, FileStorage files, Mailer mailer,
			CompanySettingsService settings, Clock clock) {
		this.invoices = invoices;
		this.repository = repository;
		this.files = files;
		this.mailer = mailer;
		this.settings = settings;
		this.clock = clock;
	}

	/** URL firmada y de corta duración del PDF; el navegador lo descarga directamente del almacén. */
	@Transactional(readOnly = true)
	public Link pdf(UUID id) {
		Invoice invoice = invoices.find(id);
		InvoiceService.requireIssued(invoice);
		Instant expiresAt = clock.instant().plus(FileStorage.DEFAULT_URL_VALIDITY);
		URI url = files.signedUrl(new FilePath(invoice.pdfPath().orElseThrow()), FileStorage.DEFAULT_URL_VALIDITY,
				invoice.fullNumber().orElseThrow() + ".pdf");
		return new Link(url, expiresAt);
	}

	/**
	 * Envía la factura en PDF al correo del cliente (o a {@code to}) con la plantilla {@code invoice}, desde el nombre
	 * de la empresa y con respuesta a su correo.
	 * @param to dirección distinta de la del cliente; {@code null} para usar la suya
	 * @param message texto opcional que se añade al correo
	 */
	@Transactional
	public InvoiceService.InvoiceView send(UUID id, String to, String message) {
		Invoice invoice = invoices.find(id);
		InvoiceService.requireIssued(invoice);
		var check = new Violations();
		String address = to != null && !to.isBlank() ? check.email("to", to)
				: invoice.customer().map(Invoice.Customer::email).orElse(null);
		if (address == null && check.isEmpty()) {
			check.add("to", "invoice.email.missing", "El cliente no tiene correo: escribe a quién enviarla.");
		}
		String text = check.optional("message", message, 1000);
		check.throwIfAny();

		CompanySettings.Details company = settings.current().details();
		Locale locale = Locale.forLanguageTag(company.language());
		byte[] content = files.read(new FilePath(invoice.pdfPath().orElseThrow()))
			.orElseThrow(() -> new IllegalStateException("The PDF of " + invoice.fullNumber().orElseThrow()
					+ " is missing from the file store"));
		String number = invoice.fullNumber().orElseThrow();

		var variables = new HashMap<String, Object>();
		variables.put("customerName", invoice.customer().orElseThrow().name());
		variables.put("invoiceNumber", number);
		variables.put("issueDate", invoice.issueDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)
			.withLocale(locale)));
		variables.put("total", money(invoice.total(), locale));
		List<Due> dues = invoice.dues();
		if (!dues.isEmpty()) {
			variables.put("dueDate", dues.getLast().date().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)
				.withLocale(locale)));
		}
		if (text != null) {
			variables.put("message", text);
		}
		String sender = Optional.ofNullable(company.tradeName()).orElse(company.legalName());
		variables.put("senderName", sender);
		mailer.send(new Mail(Email.of(address), "invoice", locale, variables, sender,
				Optional.ofNullable(company.email()).map(Email::of),
				List.of(new Mail.Attachment(number + ".pdf", "application/pdf", content))));

		Instant now = clock.instant();
		invoice.markSent(now);
		Invoice saved = repository.saveAndFlush(invoice);
		invoices.record(saved, InvoiceEvent.Kind.SENT, now, address);
		return invoices.get(id);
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
