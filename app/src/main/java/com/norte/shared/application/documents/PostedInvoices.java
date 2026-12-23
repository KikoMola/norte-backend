package com.norte.shared.application.documents;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.DueSchedule;
import com.norte.shared.domain.payment.PaymentMethod.Means;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import com.norte.shared.domain.pricing.DocumentCalculator.TaxLine;
import com.norte.shared.domain.pricing.LineData;

/**
 * Lo que un módulo de facturas ofrece a tesorería y contabilidad (hito 4): consultar una factura en firme y apuntarle
 * cobros o pagos. La implementan {@code invoicing} (cobros de clientes) y {@code purchasing} (pagos a proveedores), así
 * los dos lados se tratan igual.
 */
public interface PostedInvoices {

	/** La factura si está en firme: emitida o registrada. Un borrador o una anulada no aparecen. */
	Optional<PostedInvoice> find(UUID invoiceId);

	/** Todas las que están en firme, para ponerse al día al empezar a usar el módulo. */
	List<UUID> ids();

	/** Apunta un cobro o un pago. Valida lo mismo que hacerlo desde la factura. */
	UUID settle(UUID invoiceId, LocalDate date, Money amount, UUID paymentMethodId, String note);

	/** Quita un cobro o un pago. */
	void unsettle(UUID invoiceId, UUID settlementId);

	/**
	 * @param number el nuestro
	 * @param externalNumber el del proveedor; en una emitida, igual que {@code number}
	 * @param means cómo se paga, según su forma de pago
	 */
	record PostedInvoice(UUID id, String number, String externalNumber, UUID partyId, String partyName, LocalDate date,
			List<LineData> lines, List<TaxLine> taxes, Money total, List<Due> dues, List<Settlement> settlements,
			Means means) {

		public Money paid() {
			return settlements.stream().map(Settlement::amount).reduce(Money.zero(Money.EUR), Money::plus);
		}

		public DueSchedule schedule() {
			return new DueSchedule(dues, paid());
		}

	}

	/** Un cobro o un pago. {@code means} es {@code null} si no se dijo cómo. */
	record Settlement(UUID id, LocalDate date, Money amount, Means means) {
	}

}
