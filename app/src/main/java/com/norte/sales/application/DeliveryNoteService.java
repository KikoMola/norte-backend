package com.norte.sales.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.norte.parties.Customers;
import com.norte.parties.Customers.Customer;
import com.norte.sales.domain.DeliveryNote;
import com.norte.sales.domain.DeliveryNoteRepository;
import com.norte.sales.domain.SalesOrder;
import com.norte.sales.domain.SalesOrderRepository;
import com.norte.shared.application.documents.DocumentDelivery;
import com.norte.shared.application.documents.DocumentDelivery.Link;
import com.norte.shared.application.documents.DocumentLists;
import com.norte.shared.application.documents.DocumentPdf;
import com.norte.shared.application.documents.DocumentPdf.Party;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.pricing.LineData;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Albaranes (paso 3.5): consulta, PDF y anulación. Se crean desde el pedido. */
@Service
public class DeliveryNoteService {

	private final DeliveryNoteRepository notes;

	private final SalesOrderRepository orders;

	private final SalesOrderService orderService;

	private final Customers customers;

	private final CompanySettingsService settings;

	private final DocumentDelivery delivery;

	DeliveryNoteService(DeliveryNoteRepository notes, SalesOrderRepository orders, SalesOrderService orderService,
			Customers customers, CompanySettingsService settings, DocumentDelivery delivery) {
		this.notes = notes;
		this.orders = orders;
		this.orderService = orderService;
		this.customers = customers;
		this.settings = settings;
		this.delivery = delivery;
	}

	@Transactional(readOnly = true)
	public Window<DeliveryNote> list(String query, int limit, ScrollPosition position) {
		return notes.findBy(DocumentLists.<DeliveryNote>containing(query, "number", "partyName"),
				q -> q.sortBy(DocumentLists.ORDER).limit(limit).scroll(position));
	}

	/** Número del pedido de cada albarán. */
	@Transactional(readOnly = true)
	public Map<UUID, String> orderNumbers(Collection<DeliveryNote> list) {
		return orders.findAllById(list.stream().map(DeliveryNote::orderId).collect(Collectors.toSet()))
			.stream()
			.collect(Collectors.toMap(SalesOrder::id, SalesOrder::number));
	}

	@Transactional(readOnly = true)
	public DeliveryNote get(UUID id) {
		DeliveryNote note = find(id);
		note.lines();
		return note;
	}

	@Transactional
	public DeliveryNote voidNote(UUID id) {
		return orderService.voidNote(find(id));
	}

	/** Sin precios: acompaña a la mercancía, que la recibe quien esté en el almacén del cliente. */
	@Transactional(readOnly = true)
	public Link pdf(UUID id) {
		DeliveryNote note = find(id);
		SalesOrder order = orders.findById(note.orderId()).orElseThrow();
		Customer customer = customers.find(note.partyId()).orElseThrow();
		DeliveryNote.Address address = note.address();
		var facts = new ArrayList<String>();
		facts.add("Fecha: " + DocumentPdf.date(note.issueDate()));
		facts.add("Pedido: " + order.number());
		order.customerReference().ifPresent(reference -> facts.add("Su referencia: " + reference));
		if (note.isVoided()) {
			facts.add("ANULADO");
		}
		Money zero = Money.zero(Money.EUR);
		List<LineData> lines = note.lines()
			.stream()
			.map(line -> new LineData(null, line.description(), line.quantity(), line.unit(), zero, Percentage.ZERO,
					note.id(), Percentage.ZERO, Percentage.ZERO, zero))
			.toList();
		return delivery.link(new DocumentPdf.Document("ALBARÁN", note.number(), facts,
				Party.of(settings.current().details()), "CLIENTE",
				Party.of(note.partyName(), customer.taxId(), address.line1(), address.line2(), address.postalCode(),
						address.city(), address.province(), customer.email()),
				lines, false, List.of(), zero, zero, Optional.empty(), List.of(), note.notes(), Optional.empty()));
	}

	private DeliveryNote find(UUID id) {
		return notes.findById(id)
			.orElseThrow(() -> new NotFoundException("delivery_note.not_found", "No existe el albarán"));
	}

}
