package com.norte.sales.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.norte.sales.domain.SalesOrder.Details;
import com.norte.sales.domain.SalesOrder.Item;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.pricing.CommercialDocument.Header;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import com.norte.shared.domain.pricing.Fulfilment;
import com.norte.shared.domain.pricing.LineData;
import org.junit.jupiter.api.Test;

/** Lo entregado y lo facturado de un pedido (pasos 3.4 a 3.6). */
class SalesOrderTests {

	private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

	@Test
	void productsAreInvoicedOnceDeliveredAndServicesRightAway() {
		SalesOrder order = order(new Item(line("10"), true), new Item(line("2"), false));
		UUID tiles = order.lines().get(0).id();
		UUID service = order.lines().get(1).id();

		assertThat(order.deliveryStatus()).isEqualTo(Fulfilment.PENDING);
		assertThat(order.invoiceableQuantities()).containsOnlyKeys(service);

		order.deliver(Map.of(tiles, new BigDecimal("4")), NOW);
		assertThat(order.deliveryStatus()).isEqualTo(Fulfilment.PARTIAL);
		assertThat(order.invoiceableQuantities()).containsEntry(tiles, new BigDecimal("4"));

		order.invoice(order.invoiceableQuantities(), NOW);
		assertThat(order.invoicingStatus()).isEqualTo(Fulfilment.PARTIAL);
		assertThat(order.isInvoiceable()).isFalse();

		order.deliver(Map.of(tiles, new BigDecimal("6")), NOW);
		order.invoice(order.invoiceableQuantities(), NOW);
		assertThat(order.status()).isEqualTo(SalesOrder.Status.COMPLETED);
	}

	@Test
	void nothingGoesBeyondWhatWasOrdered() {
		SalesOrder order = order(new Item(line("3"), true));
		UUID line = order.lines().getFirst().id();

		assertThatThrownBy(() -> order.deliver(Map.of(line, new BigDecimal("3.0001")), NOW))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void onceStartedItCannotBeCancelled() {
		SalesOrder order = order(new Item(line("3"), true));
		order.deliver(Map.of(order.lines().getFirst().id(), BigDecimal.ONE), NOW);

		assertThatThrownBy(() -> order.cancel(NOW)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void anOrderOfServicesHasNothingToDeliver() {
		assertThat(order(new Item(line("1"), false)).deliveryStatus()).isEqualTo(Fulfilment.NOT_NEEDED);
	}

	private static SalesOrder order(Item... items) {
		Money zero = Money.zero(Money.EUR);
		return SalesOrder.create(UUID.randomUUID(), "PV2026-00001", null,
				new Details(new Header(UUID.randomUUID(), "Turia", LocalDate.of(2026, 12, 1), false, null), null, null,
						List.of(items), new Totals(List.of(), List.of(), zero, zero, zero, zero, zero)),
				NOW);
	}

	private static LineData line(String quantity) {
		return new LineData(null, "Línea", new BigDecimal(quantity), "unit", Money.euros("1"), Percentage.ZERO,
				UUID.randomUUID(), Percentage.of(21), Percentage.ZERO, Money.euros("1"));
	}

}
