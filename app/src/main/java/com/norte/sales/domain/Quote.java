package com.norte.sales.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.norte.shared.domain.pricing.CommercialDocument;
import com.norte.shared.domain.pricing.CommercialDocument.Header;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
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
 * Presupuesto (paso 3.3): borrador, enviado y, según conteste el cliente, aceptado o rechazado. Caducar no es un estado:
 * se deduce de la validez.
 */
@Entity
@Table(schema = "sales", name = "quote")
public class Quote extends CommercialDocument {

	@Column(nullable = false)
	private String status;

	@Column(name = "valid_until", nullable = false)
	private LocalDate validUntil;

	@Column(name = "opportunity_id")
	private UUID opportunityId;

	@Column(name = "rejection_reason", length = 500)
	private String rejectionReason;

	@Column(name = "sent_at")
	private Instant sentAt;

	@Column(name = "sent_to", length = 254)
	private String sentTo;

	@Column(name = "closed_at")
	private Instant closedAt;

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@OptimisticLock(excluded = true)
	@JoinColumn(name = "quote_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<QuoteLine> lines = new ArrayList<>();

	protected Quote() {
	}

	private Quote(UUID tenantId, String number, Details details, Instant now) {
		super(tenantId, number, details.header(), details.totals(), now);
	}

	public static Quote create(UUID tenantId, String number, Details details, Instant now) {
		var quote = new Quote(tenantId, number, details, now);
		quote.apply(details);
		return quote;
	}

	/** Cambia el presupuesto; si ya se había enviado, hay que volver a enviarlo. */
	public void update(Details details, Instant now) {
		requireOpen();
		revise(details.header(), details.totals(), now);
		apply(details);
	}

	private void apply(Details details) {
		if (details.validUntil().isBefore(details.header().issueDate())) {
			throw new IllegalArgumentException("A quote cannot expire before its date");
		}
		this.status = Status.DRAFT.code();
		this.validUntil = details.validUntil();
		this.opportunityId = details.opportunityId();
		this.lines.clear();
		for (int i = 0; i < details.lines().size(); i++) {
			this.lines.add(new QuoteLine(tenantId(), i, details.lines().get(i)));
		}
	}

	/** @param to correo al que se ha enviado; {@code null} si se ha entregado de otra forma */
	public void send(String to, Instant now) {
		requireOpen();
		this.status = Status.SENT.code();
		this.sentAt = now.truncatedTo(ChronoUnit.MICROS);
		this.sentTo = to;
		touch(now);
	}

	public void accept(Instant now) {
		close(Status.ACCEPTED, now);
	}

	public void reject(String reason, Instant now) {
		close(Status.REJECTED, now);
		this.rejectionReason = reason;
	}

	private void close(Status result, Instant now) {
		requireOpen();
		this.status = result.code();
		this.closedAt = now.truncatedTo(ChronoUnit.MICROS);
		touch(now);
	}

	private void requireOpen() {
		if (isClosed()) {
			throw new IllegalStateException("The quote is already accepted or rejected");
		}
	}

	public Status status() {
		return Status.valueOf(status.toUpperCase(Locale.ROOT));
	}

	public boolean isClosed() {
		return status() == Status.ACCEPTED || status() == Status.REJECTED;
	}

	/** El cliente no ha contestado y el precio ya no se mantiene. */
	public boolean isExpired(LocalDate today) {
		return !isClosed() && validUntil.isBefore(today);
	}

	public LocalDate validUntil() {
		return validUntil;
	}

	public Optional<UUID> opportunityId() {
		return Optional.ofNullable(opportunityId);
	}

	public Optional<String> rejectionReason() {
		return Optional.ofNullable(rejectionReason);
	}

	public Optional<Instant> sentAt() {
		return Optional.ofNullable(sentAt);
	}

	public Optional<String> sentTo() {
		return Optional.ofNullable(sentTo);
	}

	public Optional<Instant> closedAt() {
		return Optional.ofNullable(closedAt);
	}

	public List<LineData> lines() {
		return lines.stream().sorted(Comparator.comparingInt(QuoteLine::position)).map(QuoteLine::data).toList();
	}

	public enum Status {

		DRAFT, SENT, ACCEPTED, REJECTED;

		public String code() {
			return name().toLowerCase(Locale.ROOT);
		}

	}

	/** Lo que se escribe en el formulario, ya validado y calculado. */
	public record Details(Header header, LocalDate validUntil, UUID opportunityId, List<LineData> lines, Totals totals) {
	}

}
