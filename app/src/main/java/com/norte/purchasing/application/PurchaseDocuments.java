package com.norte.purchasing.application;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.norte.parties.Customers;
import com.norte.parties.Customers.Customer;
import com.norte.shared.application.pricing.LinePricing;
import com.norte.shared.application.pricing.LinePricing.LineInput;
import com.norte.shared.application.pricing.LinePricing.Priced;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.pricing.CommercialDocument.Header;
import com.norte.shared.domain.pricing.LineData;

import org.springframework.stereotype.Component;

/** Lo que comparten pedidos de compra y facturas de proveedor: comprobar el proveedor, la fecha y las líneas. */
@Component
class PurchaseDocuments {

	private final Customers parties;

	private final LinePricing pricing;

	PurchaseDocuments(Customers parties, LinePricing pricing) {
		this.parties = parties;
		this.pricing = pricing;
	}

	/** Lo que falle queda en {@code check} y entonces no hay resultado. */
	Optional<Valid> validate(Violations check, String dateField, UUID supplierId, LocalDate date, UUID withholdingTypeId,
			String notes, List<LineInput> lines) {
		Optional<Customer> supplier = Optional.empty();
		if (supplierId == null) {
			check.add("supplierId", "required", "Este campo es obligatorio.");
		}
		else {
			supplier = parties.find(supplierId).filter(Customer::isSupplier);
			if (supplier.isEmpty()) {
				check.add("supplierId", "purchase.supplier.invalid",
						"El proveedor no existe o no está marcado como proveedor.");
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
		return Optional.of(new Valid(new Header(supplierId, supplier.orElseThrow().name(), date, false, text),
				pricing.price(valid, date, false, withholdingTypeId)));
	}

	record Valid(Header header, Priced priced) {
	}

}
