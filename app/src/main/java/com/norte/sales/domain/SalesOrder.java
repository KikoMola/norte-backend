package com.norte.sales.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.norte.shared.domain.pricing.CommercialDocument;
import com.norte.shared.domain.pricing.CommercialDocument.Header;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import com.norte.shared.domain.pricing.Fulfilment;
import com.norte.shared.domain.pricing.Fulfilment.Progress;
import com.norte.shared.domain.pricing.LineData;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.hibernate.annotations.OptimisticLock;

/**
 * Pedido de venta (paso 3.4). Nace confirmado. Lo entregado y lo facturado se apuntan en cada línea; sus dos resúmenes
 * se guardan para poder filtrar el listado.
 */
@Entity
@Table(schema = "sales", name = "sales_order")
public class SalesOrder extends CommercialDocument {

	@Column(nullable = false)
	private boolean cancelled;

	@Column(name = "delivery_status", nullable = false)
	private String deliveryStatus;

	@Column(name = "invoicing_status", nullable = false)
	private String invoicingStatus;

	@Column(nullable = false)
	private boolean invoiceable;

	@Column(name = "expected_date")
	private LocalDate expectedDate;

	@Column(name = "customer_reference", length = 60)
	private String customerReference;

	@Column(name = "quote_id", updatable = false)
	private UUID quoteId;

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@OptimisticLock(excluded = true)
	@JoinColumn(name = "order_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<SalesOrderLine> lines = new ArrayList<>();

	protected SalesOrder() {
	}

	private SalesOrder(UUID tenantId, String number, Details details, Instant now) {
		super(tenantId, number, details.header(), details.totals(), now);
	}

	public static SalesOrder create(UUID tenantId, String number, UUID quoteId, Details details, Instant now) {
		var order = new SalesOrder(tenantId, number, details, now);
		order.quoteId = quoteId;
		order.apply(details);
		return order;
	}

	public void update(Details details, Instant now) {
		requireUntouched();
		revise(details.header(), details.totals(), now);
		apply(details);
	}

	private void apply(Details details) {
		this.expectedDate = details.expectedDate();
		this.customerReference = details.customerReference();
		this.lines.clear();
		for (int i = 0; i < details.lines().size(); i++) {
			Item item = details.lines().get(i);
			this.lines.add(new SalesOrderLine(tenantId(), i, item.data(), item.needsDelivery()));
		}
		summarize();
	}

	public void cancel(Instant now) {
		requireUntouched();
		this.cancelled = true;
		this.invoiceable = false;
		touch(now);
	}

	/** Apunta lo que sale; {@code quantities} es cantidad por línea y no puede pasar de lo pendiente. */
	public void deliver(Map<UUID, BigDecimal> quantities, Instant now) {
		requireConfirmed();
		quantities.forEach((lineId, quantity) -> line(lineId).deliver(quantity));
		summarize();
		touch(now);
	}

	/** Lo entregado vuelve a estar pendiente. */
	public void undeliver(Map<UUID, BigDecimal> quantities, Instant now) {
		quantities.forEach((lineId, quantity) -> line(lineId).deliver(quantity.negate()));
		summarize();
		touch(now);
	}

	/** Lo que se puede facturar ya de cada línea: lo entregado sin facturar o, si no se entrega, lo que falte. */
	public Map<UUID, BigDecimal> invoiceableQuantities() {
		var result = new LinkedHashMap<UUID, BigDecimal>();
		for (SalesOrderLine line : lines()) {
			if (line.invoiceable().signum() > 0) {
				result.put(line.id(), line.invoiceable());
			}
		}
		return result;
	}

	public void invoice(Map<UUID, BigDecimal> quantities, Instant now) {
		requireConfirmed();
		quantities.forEach((lineId, quantity) -> line(lineId).invoice(quantity));
		summarize();
		touch(now);
	}

	public void uninvoice(Map<UUID, BigDecimal> quantities, Instant now) {
		quantities.forEach((lineId, quantity) -> line(lineId).invoice(quantity.negate()));
		summarize();
		touch(now);
	}

	private void summarize() {
		this.deliveryStatus = Fulfilment.of(lines.stream()
			.filter(SalesOrderLine::needsDelivery)
			.map(line -> new Progress(line.data().quantity(), line.delivered()))
			.toList()).code();
		this.invoicingStatus = Fulfilment
			.of(lines.stream().map(line -> new Progress(line.data().quantity(), line.invoiced())).toList())
			.code();
		this.invoiceable = !invoiceableQuantities().isEmpty();
	}

	private void requireConfirmed() {
		if (cancelled) {
			throw new IllegalStateException("The order is cancelled");
		}
	}

	private void requireUntouched() {
		requireConfirmed();
		if (isInProgress()) {
			throw new IllegalStateException("The order is already delivered or invoiced in part");
		}
	}

	private SalesOrderLine line(UUID lineId) {
		return lines.stream()
			.filter(line -> line.id().equals(lineId))
			.findFirst()
			.orElseThrow(() -> new IllegalArgumentException("Unknown order line " + lineId));
	}

	public Status status() {
		if (cancelled) {
			return Status.CANCELLED;
		}
		boolean delivered = deliveryStatus() == Fulfilment.DONE || deliveryStatus() == Fulfilment.NOT_NEEDED;
		return delivered && invoicingStatus() == Fulfilment.DONE ? Status.COMPLETED : Status.CONFIRMED;
	}

	/** Se ha entregado o facturado algo: ya no se puede cambiar ni cancelar. */
	public boolean isInProgress() {
		return lines.stream().anyMatch(line -> line.delivered().signum() > 0 || line.invoiced().signum() > 0);
	}

	public Fulfilment deliveryStatus() {
		return Fulfilment.fromCode(deliveryStatus);
	}

	public Fulfilment invoicingStatus() {
		return Fulfilment.fromCode(invoicingStatus);
	}

	public boolean isInvoiceable() {
		return invoiceable;
	}

	public Optional<LocalDate> expectedDate() {
		return Optional.ofNullable(expectedDate);
	}

	public Optional<String> customerReference() {
		return Optional.ofNullable(customerReference);
	}

	public Optional<UUID> quoteId() {
		return Optional.ofNullable(quoteId);
	}

	public List<SalesOrderLine> lines() {
		return lines.stream().sorted(Comparator.comparingInt(SalesOrderLine::position)).toList();
	}

	public enum Status {

		CONFIRMED, COMPLETED, CANCELLED;

		public String code() {
			return name().toLowerCase(Locale.ROOT);
		}

	}

	/** @param needsDelivery si es un producto físico */
	public record Item(LineData data, boolean needsDelivery) {
	}

	/** Lo que se escribe en el formulario, ya validado y calculado. */
	public record Details(Header header, LocalDate expectedDate, String customerReference, List<Item> lines,
			Totals totals) {
	}

}
