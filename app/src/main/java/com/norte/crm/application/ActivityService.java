package com.norte.crm.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.norte.crm.domain.Activity;
import com.norte.crm.domain.Activity.Details;
import com.norte.crm.domain.Activity.Kind;
import com.norte.crm.domain.ActivityRepository;
import com.norte.crm.domain.Opportunity;
import com.norte.crm.domain.OpportunityRepository;
import com.norte.parties.Companies;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.users.TenantUsers;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Actividades del CRM y sus recordatorios (paso 2.7). */
@Service
public class ActivityService {

	/** Por fecha y hora y, para que el cursor sea estable, por id. */
	public static final Sort ORDER = Sort.by(Sort.Order.asc("dueAt"), Sort.Order.asc("id"));

	private final ActivityRepository activities;

	private final OpportunityRepository opportunities;

	private final Companies companies;

	private final TenantUsers users;

	private final CompanySettingsService settings;

	private final ActivityReminders reminders;

	private final Clock clock;

	ActivityService(ActivityRepository activities, OpportunityRepository opportunities, Companies companies,
			TenantUsers users, CompanySettingsService settings, ActivityReminders reminders, Clock clock) {
		this.activities = activities;
		this.opportunities = opportunities;
		this.companies = companies;
		this.users = users;
		this.settings = settings;
		this.reminders = reminders;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public Window<Activity> list(Filter filter, int limit, ScrollPosition position) {
		Specification<Activity> spec = filter.status().matching();
		if (filter.ownerId() != null && !filter.ownerId().isBlank()) {
			spec = spec.and((root, criteria, cb) -> cb.equal(root.get("ownerId"), filter.ownerId()));
		}
		if (filter.companyId() != null) {
			spec = spec.and((root, criteria, cb) -> cb.equal(root.get("companyId"), filter.companyId()));
		}
		if (filter.opportunityId() != null) {
			spec = spec.and((root, criteria, cb) -> cb.equal(root.get("opportunityId"), filter.opportunityId()));
		}
		ZoneId zone = zone();
		if (filter.dueFrom() != null) {
			Instant from = filter.dueFrom().atStartOfDay(zone).toInstant();
			spec = spec.and((root, criteria, cb) -> cb.greaterThanOrEqualTo(root.get("dueAt"), from));
		}
		if (filter.dueTo() != null) {
			Instant to = filter.dueTo().plusDays(1).atStartOfDay(zone).toInstant();
			spec = spec.and((root, criteria, cb) -> cb.lessThan(root.get("dueAt"), to));
		}
		Specification<Activity> where = spec;
		return activities.findBy(where, q -> q.sortBy(ORDER).limit(limit).scroll(position));
	}

	@Transactional(readOnly = true)
	public Activity get(UUID id) {
		return activities.findById(id)
			.orElseThrow(() -> new NotFoundException("activity.not_found", "No existe la actividad"));
	}

	@Transactional
	public Activity create(ActivityInput input) {
		users.touchCurrent();
		Activity activity = Activity.create(TenantContext.requireTenantId(), validate(input), clock.instant());
		reminders.sync(activity);
		return activities.saveAndFlush(activity);
	}

	@Transactional
	public Activity update(UUID id, ActivityInput input, long expectedVersion) {
		users.touchCurrent();
		Activity activity = get(id);
		StaleVersionException.check(expectedVersion, activity.version());
		activity.update(validate(input), clock.instant());
		reminders.sync(activity);
		return activities.saveAndFlush(activity);
	}

	@Transactional
	public Activity complete(UUID id, long expectedVersion) {
		Activity activity = get(id);
		StaleVersionException.check(expectedVersion, activity.version());
		activity.complete(clock.instant());
		reminders.sync(activity);
		return activities.saveAndFlush(activity);
	}

	@Transactional
	public Activity reopen(UUID id, long expectedVersion) {
		Activity activity = get(id);
		StaleVersionException.check(expectedVersion, activity.version());
		activity.reopen(clock.instant());
		reminders.sync(activity);
		return activities.saveAndFlush(activity);
	}

	@Transactional
	public void delete(UUID id, long expectedVersion) {
		Activity activity = get(id);
		StaleVersionException.check(expectedVersion, activity.version());
		reminders.cancel(activity);
		activities.delete(activity);
		activities.flush();
	}

	/** Nombres de empresas, contactos, oportunidades y responsables para pintar una lista sin consultas por fila. */
	@Transactional(readOnly = true)
	public Names names(Collection<Activity> list) {
		return new Names(
				companies.names(list.stream()
					.map(Activity::companyId)
					.flatMap(Optional::stream)
					.collect(Collectors.toSet())),
				companies.contactNames(list.stream()
					.map(Activity::contactId)
					.flatMap(Optional::stream)
					.collect(Collectors.toSet())),
				opportunities
					.findAllById(list.stream()
						.map(Activity::opportunityId)
						.flatMap(Optional::stream)
						.collect(Collectors.toSet()))
					.stream()
					.collect(Collectors.toMap(Opportunity::id, Opportunity::title)),
				users.names(list.stream().map(Activity::ownerId).collect(Collectors.toSet())));
	}

	private ZoneId zone() {
		return ZoneId.of(settings.current().details().timeZone());
	}

	/** Todas las reglas a la vez. La empresa sale de la oportunidad si no se da. */
	Details validate(ActivityInput input) {
		var check = new Violations();
		Optional<Kind> kind = Optional.ofNullable(input.kind()).flatMap(Kind::fromCode);
		if (kind.isEmpty()) {
			check.add("kind", "activity.kind.invalid", "Tiene que ser call, meeting, task o email.");
		}
		String subject = check.required("subject", input.subject(), Activity.SUBJECT_MAX_LENGTH);
		String notes = check.optional("notes", input.notes(), Activity.NOTES_MAX_LENGTH);
		if (input.dueAt() == null) {
			check.add("dueAt", "required", "Este campo es obligatorio.");
		}
		if (input.ownerId() == null || input.ownerId().isBlank()) {
			check.add("ownerId", "required", "Este campo es obligatorio.");
		}
		else if (users.find(input.ownerId()).isEmpty()) {
			check.add("ownerId", "activity.owner.invalid", "El responsable no es un usuario de la empresa.");
		}
		UUID companyId = input.companyId();
		if (input.opportunityId() != null) {
			Optional<Opportunity> opportunity = opportunities.findById(input.opportunityId());
			if (opportunity.isEmpty()) {
				check.add("opportunityId", "activity.opportunity.invalid", "La oportunidad no existe.");
			}
			else if (companyId == null) {
				companyId = opportunity.get().companyId();
			}
			else if (!companyId.equals(opportunity.get().companyId())) {
				check.add("opportunityId", "activity.opportunity.other_company",
						"La oportunidad es de otra empresa.");
			}
		}
		if (input.companyId() != null && !companies.exists(input.companyId())) {
			check.add("companyId", "activity.company.invalid", "La empresa no existe.");
		}
		if (input.contactId() != null) {
			if (companyId == null) {
				check.add("contactId", "activity.contact.requires_company", "Indica también la empresa del contacto.");
			}
			else if (!companies.hasContact(companyId, input.contactId())) {
				check.add("contactId", "activity.contact.invalid", "El contacto no es de esa empresa.");
			}
		}
		if (input.companyId() == null && input.contactId() == null && input.opportunityId() == null) {
			check.add("companyId", "activity.link.required",
					"Liga la actividad a una empresa, un contacto o una oportunidad.");
		}
		check.throwIfAny();
		return new Details(kind.orElseThrow(), subject, notes, input.dueAt(), input.remindAt(), input.ownerId(),
				companyId, input.contactId(), input.opportunityId());
	}

	/** Qué actividades lista: pendientes (por defecto), hechas o todas. */
	public enum StatusFilter {

		PENDING("pending"), DONE("done"), ALL("all");

		private final String parameter;

		StatusFilter(String parameter) {
			this.parameter = parameter;
		}

		public static Optional<StatusFilter> fromParameter(String parameter) {
			for (StatusFilter status : values()) {
				if (status.parameter.equals(parameter)) {
					return Optional.of(status);
				}
			}
			return Optional.empty();
		}

		Specification<Activity> matching() {
			return switch (this) {
				case PENDING -> (root, criteria, cb) -> cb.isFalse(root.get("done"));
				case DONE -> (root, criteria, cb) -> cb.isTrue(root.get("done"));
				case ALL -> Specification.unrestricted();
			};
		}

	}

	public record Filter(StatusFilter status, String ownerId, UUID companyId, UUID opportunityId, LocalDate dueFrom,
			LocalDate dueTo) {
	}

	/** Una actividad tal como llega, sin validar. */
	public record ActivityInput(String kind, String subject, String notes, Instant dueAt, Instant remindAt,
			String ownerId, UUID companyId, UUID contactId, UUID opportunityId) {
	}

	public record Names(Map<UUID, String> companies, Map<UUID, String> contacts, Map<UUID, String> opportunities,
			Map<String, String> owners) {
	}

}
