package com.norte.sales.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** Albarán (paso 3.5): lo que sale de un pedido. No se cambia: si está mal, se anula y se hace otro. */
@Entity
@Table(schema = "sales", name = "delivery_note")
public class DeliveryNote {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, updatable = false, length = 20)
	private String number;

	@Column(nullable = false)
	private boolean voided;

	@Column(name = "order_id", nullable = false, updatable = false)
	private UUID orderId;

	@Column(name = "party_id", nullable = false, updatable = false)
	private UUID partyId;

	@Column(name = "party_name", nullable = false, updatable = false, length = 200)
	private String partyName;

	@Embedded
	private Address address;

	@Column(name = "issue_date", nullable = false, updatable = false)
	private LocalDate issueDate;

	@Column(updatable = false, length = 1000)
	private String notes;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@JoinColumn(name = "delivery_note_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<DeliveryNoteLine> lines = new ArrayList<>();

	protected DeliveryNote() {
	}

	/** @param quantities cantidad que sale de cada línea del pedido */
	public static DeliveryNote issue(SalesOrder order, String number, LocalDate date, Address address, String notes,
			Map<UUID, BigDecimal> quantities, Instant now) {
		var note = new DeliveryNote();
		note.id = UUID.randomUUID();
		note.tenantId = order.tenantId();
		note.number = Objects.requireNonNull(number, "number");
		note.orderId = order.id();
		note.partyId = order.partyId();
		note.partyName = order.partyName();
		note.address = address;
		note.issueDate = Objects.requireNonNull(date, "date");
		note.notes = notes;
		note.createdAt = now.truncatedTo(ChronoUnit.MICROS);
		for (SalesOrderLine line : order.lines()) {
			BigDecimal quantity = quantities.get(line.id());
			if (quantity != null) {
				note.lines.add(new DeliveryNoteLine(note.tenantId, note.lines.size(), line, quantity));
			}
		}
		if (note.lines.isEmpty()) {
			throw new IllegalArgumentException("A delivery note needs lines");
		}
		return note;
	}

	/** Se anula; no se borra, para que la numeración se entienda. */
	public void voidIt() {
		if (voided) {
			throw new IllegalStateException("The delivery note is already voided");
		}
		this.voided = true;
	}

	public UUID id() {
		return id;
	}

	public UUID tenantId() {
		return tenantId;
	}

	public String number() {
		return number;
	}

	public boolean isVoided() {
		return voided;
	}

	public UUID orderId() {
		return orderId;
	}

	public UUID partyId() {
		return partyId;
	}

	public String partyName() {
		return partyName;
	}

	public Address address() {
		return address == null ? new Address(null, null, null, null, null, null) : address;
	}

	public LocalDate issueDate() {
		return issueDate;
	}

	public Optional<String> notes() {
		return Optional.ofNullable(notes);
	}

	public Instant createdAt() {
		return createdAt;
	}

	public List<DeliveryNoteLine> lines() {
		return lines.stream().sorted(Comparator.comparingInt(DeliveryNoteLine::position)).toList();
	}

	/** Lo que salió de cada línea del pedido. */
	public Map<UUID, BigDecimal> quantities() {
		return lines.stream().collect(Collectors.toMap(DeliveryNoteLine::orderLineId, DeliveryNoteLine::quantity));
	}

	/** Dirección de entrega, congelada. */
	@Embeddable
	public record Address(@Column(name = "address_line1", length = 200) String line1,
			@Column(name = "address_line2", length = 200) String line2,
			@Column(name = "postal_code", length = 16) String postalCode, @Column(length = 100) String city,
			@Column(length = 100) String province, @Column(length = 2, columnDefinition = "char(2)") String country) {
	}

}
