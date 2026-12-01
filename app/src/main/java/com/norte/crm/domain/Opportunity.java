package com.norte.crm.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.norte.shared.domain.error.ConflictException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.envers.Audited;

/**
 * Oportunidad de venta (paso 2.5): una empresa, un importe previsto y una fecha de cierre, que avanza por las etapas del
 * embudo hasta ganarse o perderse. Cerrada recuerda la etapa en la que se cerró y no se edita: se reabre.
 */
@Entity
@Audited
@Table(schema = "crm", name = "opportunity")
public class Opportunity {

	public static final int TITLE_MAX_LENGTH = 200;

	public static final int DESCRIPTION_MAX_LENGTH = 2000;

	public static final int NOTE_MAX_LENGTH = 1000;

	public static final String CLOSED = "opportunity.closed";

	public static final String NOT_CLOSED = "opportunity.not_closed";

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, length = TITLE_MAX_LENGTH)
	private String title;

	@Column(name = "company_id", nullable = false)
	private UUID companyId;

	@Column(name = "contact_id")
	private UUID contactId;

	@Column(nullable = false, precision = 19, scale = 4)
	private BigDecimal amount;

	@Column(nullable = false)
	private int probability;

	@Column(name = "expected_close_date", nullable = false)
	private LocalDate expectedCloseDate;

	@Column(name = "owner_id", nullable = false)
	private String ownerId;

	@Column(name = "stage_id", nullable = false)
	private UUID stageId;

	@Column(nullable = false)
	private String status;

	@Column(name = "closed_at")
	private Instant closedAt;

	@Column(name = "loss_reason")
	private String lossReason;

	@Column(name = "close_note", length = NOTE_MAX_LENGTH)
	private String closeNote;

	@Column(length = DESCRIPTION_MAX_LENGTH)
	private String description;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected Opportunity() {
	}

	public static Opportunity create(UUID tenantId, Details details, int probability, Instant now) {
		var opportunity = new Opportunity();
		opportunity.id = UUID.randomUUID();
		opportunity.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		opportunity.status = Status.OPEN.code();
		opportunity.createdAt = truncate(now);
		opportunity.apply(details, probability, now);
		return opportunity;
	}

	/** Sustituye sus datos; solo abierta. */
	public void update(Details details, int probability, Instant now) {
		requireOpen();
		apply(details, probability, now);
	}

	/** Cambia de etapa tomando su probabilidad; solo abierta. */
	public void moveTo(UUID stageId, int probability, Instant now) {
		requireOpen();
		this.stageId = Objects.requireNonNull(stageId, "stageId");
		this.probability = checkProbability(probability);
		this.updatedAt = truncate(now);
	}

	public void win(String note, Instant now) {
		requireOpen();
		close(Status.WON, 100, null, note, now);
	}

	public void lose(LossReason reason, String note, Instant now) {
		requireOpen();
		close(Status.LOST, 0, Objects.requireNonNull(reason, "reason"), note, now);
	}

	/** Vuelve a abierta en la etapa en que se cerró, con la probabilidad de esa etapa. */
	public void reopen(int stageProbability, Instant now) {
		if (status() == Status.OPEN) {
			throw new ConflictException(NOT_CLOSED, "La oportunidad ya está abierta");
		}
		this.status = Status.OPEN.code();
		this.probability = checkProbability(stageProbability);
		this.closedAt = null;
		this.lossReason = null;
		this.closeNote = null;
		this.updatedAt = truncate(now);
	}

	private void close(Status to, int probability, LossReason reason, String note, Instant now) {
		this.status = to.code();
		this.probability = probability;
		this.lossReason = reason == null ? null : reason.code();
		this.closeNote = note;
		this.closedAt = truncate(now);
		this.updatedAt = truncate(now);
	}

	private void apply(Details details, int probability, Instant now) {
		Objects.requireNonNull(details, "details");
		if (details.amount().signum() < 0) {
			throw new IllegalArgumentException("Amount must not be negative");
		}
		this.title = details.title();
		this.companyId = details.companyId();
		this.contactId = details.contactId();
		this.amount = details.amount();
		this.expectedCloseDate = details.expectedCloseDate();
		this.ownerId = details.ownerId();
		this.stageId = details.stageId();
		this.description = details.description();
		this.probability = checkProbability(probability);
		this.updatedAt = truncate(now);
	}

	private void requireOpen() {
		if (status() != Status.OPEN) {
			throw new ConflictException(CLOSED, "La oportunidad está cerrada: reábrela para cambiarla");
		}
	}

	private static int checkProbability(int probability) {
		if (probability < 0 || probability > 100) {
			throw new IllegalArgumentException("Probability out of range");
		}
		return probability;
	}

	private static Instant truncate(Instant now) {
		return Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
	}

	public UUID id() {
		return id;
	}

	public UUID tenantId() {
		return tenantId;
	}

	public Details details() {
		return new Details(title, companyId, contactId, amount, expectedCloseDate, ownerId, stageId, description);
	}

	public String title() {
		return title;
	}

	public UUID companyId() {
		return companyId;
	}

	public Optional<UUID> contactId() {
		return Optional.ofNullable(contactId);
	}

	public BigDecimal amount() {
		return amount;
	}

	public int probability() {
		return probability;
	}

	public LocalDate expectedCloseDate() {
		return expectedCloseDate;
	}

	public String ownerId() {
		return ownerId;
	}

	public UUID stageId() {
		return stageId;
	}

	public Status status() {
		return Status.fromCode(status).orElseThrow();
	}

	public Optional<Instant> closedAt() {
		return Optional.ofNullable(closedAt);
	}

	public Optional<LossReason> lossReason() {
		return Optional.ofNullable(lossReason).flatMap(LossReason::fromCode);
	}

	public Optional<String> closeNote() {
		return Optional.ofNullable(closeNote);
	}

	public Optional<String> description() {
		return Optional.ofNullable(description);
	}

	public long version() {
		return version == null ? 0 : version;
	}

	public Instant createdAt() {
		return createdAt;
	}

	public Instant updatedAt() {
		return updatedAt;
	}

	/**
	 * Datos editables.
	 * @param amount en euros, sin impuestos
	 * @param ownerId usuario responsable (Keycloak {@code sub})
	 */
	public record Details(String title, UUID companyId, UUID contactId, BigDecimal amount, LocalDate expectedCloseDate,
			String ownerId, UUID stageId, String description) {

		public Details {
			Objects.requireNonNull(title, "title");
			Objects.requireNonNull(companyId, "companyId");
			Objects.requireNonNull(amount, "amount");
			Objects.requireNonNull(expectedCloseDate, "expectedCloseDate");
			Objects.requireNonNull(ownerId, "ownerId");
			Objects.requireNonNull(stageId, "stageId");
		}

	}

	public enum Status {

		OPEN("open"), WON("won"), LOST("lost");

		private final String code;

		Status(String code) {
			this.code = code;
		}

		public String code() {
			return code;
		}

		public static Optional<Status> fromCode(String code) {
			return Arrays.stream(values()).filter(status -> status.code.equals(code)).findFirst();
		}

	}

	/** Motivo de pérdida; el código es el del contrato y la base de datos. */
	public enum LossReason {

		PRICE("price"), COMPETITOR("competitor"), TIMING("timing"), NO_BUDGET("no_budget"),
		NO_DECISION("no_decision"), NO_RESPONSE("no_response"), OTHER("other");

		private final String code;

		LossReason(String code) {
			this.code = code;
		}

		public String code() {
			return code;
		}

		public static Optional<LossReason> fromCode(String code) {
			return Arrays.stream(values()).filter(reason -> reason.code.equals(code)).findFirst();
		}

	}

}
