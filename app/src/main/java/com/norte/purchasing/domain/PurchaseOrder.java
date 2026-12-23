package com.norte.purchasing.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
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

/** Pedido de compra (paso 4.1): borrador, enviado al proveedor y recibido por partes. */
@Entity
@Table(schema = "purchasing", name = "purchase_order")
public class PurchaseOrder extends CommercialDocument {

	@Column(nullable = false)
	private String state;

	@Column(name = "receipt_status", nullable = false)
	private String receiptStatus;

	@Column(name = "expected_date")
	private LocalDate expectedDate;

	@Column(name = "sent_at")
	private Instant sentAt;

	@Column(name = "sent_to", length = 254)
	private String sentTo;

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@OptimisticLock(excluded = true)
	@JoinColumn(name = "order_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<PurchaseOrderLine> lines = new ArrayList<>();

	protected PurchaseOrder() {
	}

	private PurchaseOrder(UUID tenantId, String number, Details details, Instant now) {
		super(tenantId, number, details.header(), details.totals(), now);
	}

	public static PurchaseOrder create(UUID tenantId, String number, Details details, Instant now) {
		var order = new PurchaseOrder(tenantId, number, details, now);
		order.apply(details);
		return order;
	}

	/** Cambia el pedido; si ya se había enviado, hay que volver a enviarlo. */
	public void update(Details details, Instant now) {
		requireUntouched();
		revise(details.header(), details.totals(), now);
		apply(details);
	}

	private void apply(Details details) {
		this.state = State.DRAFT.code();
		this.expectedDate = details.expectedDate();
		this.lines.clear();
		for (int i = 0; i < details.lines().size(); i++) {
			Item item = details.lines().get(i);
			this.lines.add(new PurchaseOrderLine(tenantId(), i, item.data(), item.needsReceipt()));
		}
		summarize();
	}

	/** @param to correo al que se ha enviado; {@code null} si se ha entregado de otra forma */
	public void send(String to, Instant now) {
		requireLive();
		this.state = State.SENT.code();
		this.sentAt = now.truncatedTo(ChronoUnit.MICROS);
		this.sentTo = to;
		touch(now);
	}

	public void cancel(Instant now) {
		requireUntouched();
		this.state = State.CANCELLED.code();
		touch(now);
	}

	/** Apunta lo que llega; {@code quantities} es cantidad por línea y no puede pasar de lo pendiente. */
	public void receive(Map<UUID, BigDecimal> quantities, Instant now) {
		if (state() != State.SENT) {
			throw new IllegalStateException("Only a sent order can be received");
		}
		quantities.forEach((lineId, quantity) -> line(lineId).receive(quantity));
		summarize();
		touch(now);
	}

	/** Lo recibido vuelve a estar pendiente. */
	public void unreceive(Map<UUID, BigDecimal> quantities, Instant now) {
		quantities.forEach((lineId, quantity) -> line(lineId).receive(quantity.negate()));
		summarize();
		touch(now);
	}

	private void summarize() {
		this.receiptStatus = Fulfilment.of(lines.stream()
			.filter(PurchaseOrderLine::needsReceipt)
			.map(line -> new Progress(line.data().quantity(), line.received()))
			.toList()).code();
	}

	private void requireLive() {
		if (state() == State.CANCELLED) {
			throw new IllegalStateException("The order is cancelled");
		}
	}

	private void requireUntouched() {
		requireLive();
		if (isInProgress()) {
			throw new IllegalStateException("The order is already received in part");
		}
	}

	private PurchaseOrderLine line(UUID lineId) {
		return lines.stream()
			.filter(line -> line.id().equals(lineId))
			.findFirst()
			.orElseThrow(() -> new IllegalArgumentException("Unknown order line " + lineId));
	}

	public Status status() {
		return switch (state()) {
			case DRAFT -> Status.DRAFT;
			case CANCELLED -> Status.CANCELLED;
			case SENT -> receiptStatus() == Fulfilment.DONE || receiptStatus() == Fulfilment.NOT_NEEDED
					? Status.COMPLETED : Status.SENT;
		};
	}

	/** Se ha recibido algo: ya no se puede cambiar ni cancelar. */
	public boolean isInProgress() {
		return lines.stream().anyMatch(line -> line.received().signum() > 0);
	}

	State state() {
		return State.valueOf(state.toUpperCase(Locale.ROOT));
	}

	public Fulfilment receiptStatus() {
		return Fulfilment.fromCode(receiptStatus);
	}

	public Optional<LocalDate> expectedDate() {
		return Optional.ofNullable(expectedDate);
	}

	public Optional<Instant> sentAt() {
		return Optional.ofNullable(sentAt);
	}

	public Optional<String> sentTo() {
		return Optional.ofNullable(sentTo);
	}

	public List<PurchaseOrderLine> lines() {
		return lines.stream().sorted(Comparator.comparingInt(PurchaseOrderLine::position)).toList();
	}

	/** Lo que se guarda. {@link Status} añade si está completado, que se deduce de lo recibido. */
	enum State {

		DRAFT, SENT, CANCELLED;

		String code() {
			return name().toLowerCase(Locale.ROOT);
		}

	}

	public enum Status {

		DRAFT, SENT, COMPLETED, CANCELLED;

		public String code() {
			return name().toLowerCase(Locale.ROOT);
		}

	}

	/** @param needsReceipt si es un producto físico */
	public record Item(LineData data, boolean needsReceipt) {
	}

	/** Lo que se escribe en el formulario, ya validado y calculado. */
	public record Details(Header header, LocalDate expectedDate, List<Item> lines, Totals totals) {
	}

}
