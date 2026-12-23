package com.norte.sales.application;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.norte.parties.Customers;
import com.norte.parties.Customers.Customer;
import com.norte.shared.application.documents.DocumentPdf;
import com.norte.shared.application.documents.DocumentPdf.Party;
import com.norte.shared.application.pricing.LinePricing;
import com.norte.shared.application.pricing.LinePricing.LineInput;
import com.norte.shared.application.pricing.LinePricing.Priced;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.pricing.CommercialDocument;
import com.norte.shared.domain.pricing.CommercialDocument.Header;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import com.norte.shared.domain.pricing.LineData;

import org.springframework.stereotype.Component;

/** Lo que comparten presupuestos y pedidos: validar la cabecera y las líneas, y su PDF. */
@Component
class SalesDocuments {

	private final Customers customers;

	private final LinePricing pricing;

	private final CompanySettingsService settings;

	SalesDocuments(Customers customers, LinePricing pricing, CompanySettingsService settings) {
		this.customers = customers;
		this.pricing = pricing;
		this.settings = settings;
	}

	/** Comprueba cliente, fecha, notas y líneas; lo que falle queda en {@code check} y entonces no hay resultado. */
	Optional<Valid> validate(Violations check, String dateField, UUID customerId, LocalDate date,
			boolean equivalenceSurcharge, String notes, List<LineInput> lines) {
		Optional<Customer> customer = Optional.empty();
		if (customerId == null) {
			check.add("customerId", "required", "Este campo es obligatorio.");
		}
		else {
			customer = customers.find(customerId).filter(Customer::isCustomer);
			if (customer.isEmpty()) {
				check.add("customerId", "invoice.customer.invalid",
						"El cliente no existe o no está marcado como cliente.");
			}
		}
		if (date == null) {
			check.add(dateField, "required", "Este campo es obligatorio.");
		}
		String text = check.optional("notes", notes, 1000);
		List<LineData> valid = pricing.validateOrder(check, lines, date);
		if (!check.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(new Valid(
				new Header(customerId, customer.orElseThrow().name(), date, equivalenceSurcharge, text),
				pricing.price(valid, date, equivalenceSurcharge, null)));
	}

	Totals totals(CommercialDocument document, List<LineData> lines) {
		return pricing.totals(lines, document.issueDate(), document.equivalenceSurcharge(), null);
	}

	/** El PDF con los datos actuales del cliente. */
	DocumentPdf.Document pdf(String title, CommercialDocument document, List<String> facts, List<LineData> lines) {
		Customer customer = customers.find(document.partyId()).orElseThrow();
		Totals totals = totals(document, lines);
		return new DocumentPdf.Document(title, document.number(), facts, Party.of(settings.current().details()),
				"CLIENTE",
				Party.of(customer.name(), customer.taxId(), customer.addressLine1(), customer.addressLine2(),
						customer.postalCode(), customer.city(), customer.province(), customer.email()),
				lines, true, totals.taxes(), totals.base(), totals.total(), Optional.empty(), List.of(),
				document.notes(), Optional.empty());
	}

	record Valid(Header header, Priced priced) {
	}

}
