package com.norte.crm.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * Actividad comercial (paso 2.7): llamada, reunión, tarea o email, ligada a una empresa, un contacto o una oportunidad,
 * con su responsable y cuándo es. Puede llevar un recordatorio por correo, que envía un trabajo de JobRunr.
 */
@Entity
@Table(schema = "crm", name = "activity")
public class Activity {

	public static final int SUBJECT_MAX_LENGTH = 200;

	public static final int NOTES_MAX_LENGTH = 4000;

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false)
	private String kind;

	@Column(nullable = false, length = SUBJECT_MAX_LENGTH)
	private String subject;

	@Column(length = NOTES_MAX_LENGTH)
	private String notes;

	@Column(name = "due_at", nullable = false)
	private Instant dueAt;

	@Column(name = "remind_at")
	private Instant remindAt;

	@Column(name = "reminder_job_id")
	private UUID reminderJobId;

	@Column(name = "reminder_sent_at")
	private Instant reminderSentAt;

	@Column(name = "owner_id", nullable = false)
	private String ownerId;

	@Column(name = "company_id")
	private UUID companyId;

	@Column(name = "contact_id")
	private UUID contactId;

	@Column(name = "opportunity_id")
	private UUID opportunityId;

	@Column(nullable = false)
	private boolean done;

	@Column(name = "done_at")
	private Instant doneAt;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected Activity() {
	}

	public static Activity create(UUID tenantId, Details details, Instant now) {
		var activity = new Activity();
		activity.id = UUID.randomUUID();
		activity.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		activity.createdAt = truncate(now);
		activity.update(details, now);
		return activity;
	}

	/** Sustituye sus datos. Si cambia cuándo avisar, el recordatorio vuelve a estar por enviar. */
	public void update(Details details, Instant now) {
		Objects.requireNonNull(details, "details");
		if (!Objects.equals(this.remindAt, truncateOrNull(details.remindAt()))) {
			this.reminderSentAt = null;
		}
		this.kind = details.kind().code();
		this.subject = details.subject();
		this.notes = details.notes();
		this.dueAt = truncate(details.dueAt());
		this.remindAt = truncateOrNull(details.remindAt());
		this.ownerId = details.ownerId();
		this.companyId = details.companyId();
		this.contactId = details.contactId();
		this.opportunityId = details.opportunityId();
		this.updatedAt = truncate(now);
	}

	public void complete(Instant now) {
		if (!done) {
			this.done = true;
			this.doneAt = truncate(now);
			this.updatedAt = truncate(now);
		}
	}

	public void reopen(Instant now) {
		if (done) {
			this.done = false;
			this.doneAt = null;
			this.updatedAt = truncate(now);
		}
	}

	/**
	 * Si hay que programar un recordatorio a partir de ahora: pendiente, con hora de aviso futura y aún sin enviar.
	 */
	public boolean needsReminder(Instant now) {
		return !done && remindAt != null && reminderSentAt == null && remindAt.isAfter(now);
	}

	/** Si el recordatorio programado para {@code at} sigue valiendo cuando llega su hora. */
	public boolean isReminderDue(Instant at) {
		return !done && reminderSentAt == null && remindAt != null && remindAt.equals(truncate(at));
	}

	public void reminderScheduled(UUID jobId) {
		this.reminderJobId = jobId;
	}

	public void reminderSent(Instant now) {
		this.reminderSentAt = truncate(now);
		this.reminderJobId = null;
	}

	private static Instant truncate(Instant instant) {
		return Objects.requireNonNull(instant, "instant").truncatedTo(ChronoUnit.MICROS);
	}

	private static Instant truncateOrNull(Instant instant) {
		return instant == null ? null : truncate(instant);
	}

	public UUID id() {
		return id;
	}

	public UUID tenantId() {
		return tenantId;
	}

	public Details details() {
		return new Details(Kind.fromCode(kind).orElseThrow(), subject, notes, dueAt, remindAt, ownerId, companyId,
				contactId, opportunityId);
	}

	public Kind kind() {
		return Kind.fromCode(kind).orElseThrow();
	}

	public String subject() {
		return subject;
	}

	public Optional<String> notes() {
		return Optional.ofNullable(notes);
	}

	public Instant dueAt() {
		return dueAt;
	}

	public Optional<Instant> remindAt() {
		return Optional.ofNullable(remindAt);
	}

	public Optional<UUID> reminderJobId() {
		return Optional.ofNullable(reminderJobId);
	}

	public Optional<Instant> reminderSentAt() {
		return Optional.ofNullable(reminderSentAt);
	}

	public String ownerId() {
		return ownerId;
	}

	public Optional<UUID> companyId() {
		return Optional.ofNullable(companyId);
	}

	public Optional<UUID> contactId() {
		return Optional.ofNullable(contactId);
	}

	public Optional<UUID> opportunityId() {
		return Optional.ofNullable(opportunityId);
	}

	public boolean done() {
		return done;
	}

	public Optional<Instant> doneAt() {
		return Optional.ofNullable(doneAt);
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

	/** Datos editables; ya llegan validados. */
	public record Details(Kind kind, String subject, String notes, Instant dueAt, Instant remindAt, String ownerId,
			UUID companyId, UUID contactId, UUID opportunityId) {

		public Details {
			Objects.requireNonNull(kind, "kind");
			Objects.requireNonNull(subject, "subject");
			Objects.requireNonNull(dueAt, "dueAt");
			Objects.requireNonNull(ownerId, "ownerId");
		}

	}

	public enum Kind {

		CALL("call"), MEETING("meeting"), TASK("task"), EMAIL("email");

		private final String code;

		Kind(String code) {
			this.code = code;
		}

		public String code() {
			return code;
		}

		public static Optional<Kind> fromCode(String code) {
			return Arrays.stream(values()).filter(kind -> kind.code.equals(code)).findFirst();
		}

	}

}
