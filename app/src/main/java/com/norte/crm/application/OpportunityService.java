package com.norte.crm.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.norte.crm.OpportunityLost;
import com.norte.crm.OpportunityWon;
import com.norte.crm.domain.Opportunity;
import com.norte.crm.domain.Opportunity.Details;
import com.norte.crm.domain.Opportunity.LossReason;
import com.norte.crm.domain.Opportunity.Status;
import com.norte.crm.domain.OpportunityRepository;
import com.norte.crm.domain.OpportunityRepository.ClosedFigures;
import com.norte.crm.domain.OpportunityRepository.StageFigures;
import com.norte.crm.domain.OpportunityStage;
import com.norte.parties.Companies;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.audit.History;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.users.TenantUsers;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Oportunidades y embudo (paso 2.5). */
@Service
public class OpportunityService {

	/** Por cierre previsto y, para que el cursor sea estable, por id. */
	public static final Sort ORDER = Sort.by(Sort.Order.asc("expectedCloseDate"), Sort.Order.asc("id"));

	/** Cuántas empresas como mucho entran en una búsqueda por nombre de empresa. */
	static final int COMPANY_MATCHES = 200;

	private final OpportunityRepository opportunities;

	private final OpportunityStageService stages;

	private final Companies companies;

	private final TenantUsers users;

	private final CompanySettingsService settings;

	private final ApplicationEventPublisher events;

	private final History history;

	private final Clock clock;

	OpportunityService(OpportunityRepository opportunities, OpportunityStageService stages, Companies companies,
			TenantUsers users, CompanySettingsService settings, ApplicationEventPublisher events, History history,
			Clock clock) {
		this.opportunities = opportunities;
		this.stages = stages;
		this.companies = companies;
		this.users = users;
		this.settings = settings;
		this.events = events;
		this.history = history;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public Window<Opportunity> list(Filter filter, int limit, ScrollPosition position) {
		Specification<Opportunity> spec = filter.status().matching();
		if (filter.stageId() != null) {
			spec = spec.and((root, criteria, cb) -> cb.equal(root.get("stageId"), filter.stageId()));
		}
		if (filter.companyId() != null) {
			spec = spec.and((root, criteria, cb) -> cb.equal(root.get("companyId"), filter.companyId()));
		}
		if (filter.ownerId() != null && !filter.ownerId().isBlank()) {
			spec = spec.and((root, criteria, cb) -> cb.equal(root.get("ownerId"), filter.ownerId()));
		}
		if (filter.query() != null && !filter.query().isBlank()) {
			spec = spec.and(matching(filter.query().strip(), companies.idsMatching(filter.query(), COMPANY_MATCHES)));
		}
		Specification<Opportunity> where = spec;
		return opportunities.findBy(where, q -> q.sortBy(ORDER).limit(limit).scroll(position));
	}

	@Transactional(readOnly = true)
	public Opportunity get(UUID id) {
		return opportunities.findById(id)
			.orElseThrow(() -> new NotFoundException("opportunity.not_found", "No existe la oportunidad"));
	}

	@Transactional
	public Opportunity create(OpportunityInput input) {
		users.touchCurrent();
		Valid valid = validate(input);
		return opportunities
			.saveAndFlush(Opportunity.create(TenantContext.requireTenantId(), valid.details(), valid.probability(),
					clock.instant()));
	}

	@Transactional
	public Opportunity update(UUID id, OpportunityInput input, long expectedVersion) {
		users.touchCurrent();
		Opportunity opportunity = get(id);
		StaleVersionException.check(expectedVersion, opportunity.version());
		Valid valid = validate(input);
		opportunity.update(valid.details(), valid.probability(), clock.instant());
		return opportunities.saveAndFlush(opportunity);
	}

	@Transactional
	public Opportunity move(UUID id, UUID stageId, long expectedVersion) {
		Opportunity opportunity = get(id);
		StaleVersionException.check(expectedVersion, opportunity.version());
		OpportunityStage stage = stage(stageId, "stageId");
		opportunity.moveTo(stage.id(), stage.probability(), clock.instant());
		return opportunities.saveAndFlush(opportunity);
	}

	@Transactional
	public Opportunity win(UUID id, String note, long expectedVersion) {
		Opportunity opportunity = get(id);
		StaleVersionException.check(expectedVersion, opportunity.version());
		String valid = note(note);
		Instant now = clock.instant();
		opportunity.win(valid, now);
		Opportunity saved = opportunities.saveAndFlush(opportunity);
		events.publishEvent(new OpportunityWon(saved.tenantId(), saved.id(), saved.companyId(), saved.ownerId(),
				saved.amount(), saved.closedAt().orElse(now)));
		return saved;
	}

	@Transactional
	public Opportunity lose(UUID id, String reason, String note, long expectedVersion) {
		Opportunity opportunity = get(id);
		StaleVersionException.check(expectedVersion, opportunity.version());
		var check = new Violations();
		Optional<LossReason> lossReason = Optional.ofNullable(reason).flatMap(LossReason::fromCode);
		if (lossReason.isEmpty()) {
			check.add("reason", "opportunity.loss_reason.invalid", "El motivo no es uno de los admitidos.");
		}
		String valid = check.optional("note", note, Opportunity.NOTE_MAX_LENGTH);
		check.throwIfAny();
		Instant now = clock.instant();
		opportunity.lose(lossReason.orElseThrow(), valid, now);
		Opportunity saved = opportunities.saveAndFlush(opportunity);
		events.publishEvent(new OpportunityLost(saved.tenantId(), saved.id(), saved.companyId(), saved.ownerId(),
				saved.amount(), lossReason.orElseThrow().code(), saved.closedAt().orElse(now)));
		return saved;
	}

	@Transactional
	public Opportunity reopen(UUID id, long expectedVersion) {
		Opportunity opportunity = get(id);
		StaleVersionException.check(expectedVersion, opportunity.version());
		opportunity.reopen(stage(opportunity.stageId(), "stageId").probability(), clock.instant());
		return opportunities.saveAndFlush(opportunity);
	}

	@Transactional(readOnly = true)
	public History.Page history(UUID id, OptionalLong before, int limit) {
		get(id);
		Map<UUID, String> stageNames = stages.list()
			.stream()
			.collect(Collectors.toMap(OpportunityStage::id, OpportunityStage::name));
		return history.of(Opportunity.class, id, before, limit, opportunity -> historyFields(opportunity, stageNames));
	}

	/** Campos que se enseñan en el historial, con los nombres del contrato; la etapa, por su nombre. */
	static Map<String, String> historyFields(Opportunity opportunity, Map<UUID, String> stageNames) {
		var fields = new LinkedHashMap<String, String>();
		fields.put("title", opportunity.title());
		fields.put("amount", opportunity.amount().stripTrailingZeros().toPlainString());
		fields.put("probability", String.valueOf(opportunity.probability()));
		fields.put("expectedCloseDate", opportunity.expectedCloseDate().toString());
		fields.put("ownerId", opportunity.ownerId());
		fields.put("stage", stageNames.getOrDefault(opportunity.stageId(), opportunity.stageId().toString()));
		fields.put("status", opportunity.status().code());
		fields.put("lossReason", opportunity.lossReason().map(LossReason::code).orElse(null));
		fields.put("closeNote", opportunity.closeNote().orElse(null));
		fields.put("description", opportunity.description().orElse(null));
		return fields;
	}

	/** Embudo abierto por etapa (todas, aunque estén vacías) y lo cerrado este mes en la zona de la empresa. */
	@Transactional(readOnly = true)
	public Summary summary(String ownerId) {
		String owner = ownerId == null || ownerId.isBlank() ? null : ownerId;
		Map<UUID, StageFigures> byStage = opportunities.openByStage(owner)
			.stream()
			.collect(Collectors.toMap(StageFigures::getStageId, Function.identity()));
		List<StageSummary> perStage = new ArrayList<>();
		long count = 0;
		BigDecimal amount = BigDecimal.ZERO;
		BigDecimal weighted = BigDecimal.ZERO;
		for (OpportunityStage stage : stages.list()) {
			StageFigures figures = byStage.get(stage.id());
			Figures stageFigures = figures == null ? Figures.EMPTY
					: new Figures(figures.getCount(), figures.getAmount(), weighted(figures.getWeighted()));
			perStage.add(new StageSummary(stage.id(), stage.name(), stageFigures));
			if (figures != null) {
				count += figures.getCount();
				amount = amount.add(figures.getAmount());
				weighted = weighted.add(figures.getWeighted());
			}
		}
		ZoneId zone = ZoneId.of(settings.current().details().timeZone());
		LocalDate today = LocalDate.now(clock.withZone(zone));
		Instant from = today.withDayOfMonth(1).atStartOfDay(zone).toInstant();
		Instant to = today.withDayOfMonth(1).plusMonths(1).atStartOfDay(zone).toInstant();
		return new Summary(perStage, new Figures(count, amount, weighted(weighted)),
				closed(opportunities.closedBetween(Status.WON.code(), from, to, owner)),
				closed(opportunities.closedBetween(Status.LOST.code(), from, to, owner)));
	}

	/** Nombres de empresas, contactos, responsables y etapas para pintar una lista sin consultas por fila. */
	@Transactional(readOnly = true)
	public Names names(Collection<Opportunity> list) {
		return new Names(companies.names(list.stream().map(Opportunity::companyId).collect(Collectors.toSet())),
				companies.contactNames(list.stream()
					.map(Opportunity::contactId)
					.flatMap(Optional::stream)
					.collect(Collectors.toSet())),
				users.names(list.stream().map(Opportunity::ownerId).collect(Collectors.toSet())), stages.list()
					.stream()
					.collect(Collectors.toMap(OpportunityStage::id, OpportunityStage::name)));
	}

	/** Importe × probabilidad / 100, redondeado una sola vez a céntimos. */
	public static BigDecimal weighted(BigDecimal amountTimesProbability) {
		return amountTimesProbability.movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
	}

	private static Figures closed(ClosedFigures figures) {
		return new Figures(figures.getCount(), figures.getAmount(), figures.getAmount());
	}

	private OpportunityStage stage(UUID stageId, String field) {
		OpportunityStage stage = stageId == null ? null : stages.byId().get(stageId);
		if (stage == null) {
			var check = new Violations();
			check.add(field, "opportunity.stage.invalid", "La etapa no existe.");
			check.throwIfAny();
		}
		return stage;
	}

	private static String note(String note) {
		var check = new Violations();
		String valid = check.optional("note", note, Opportunity.NOTE_MAX_LENGTH);
		check.throwIfAny();
		return valid;
	}

	/** Todas las reglas a la vez, para que el usuario vea todos sus errores en un solo intento. */
	Valid validate(OpportunityInput input) {
		var check = new Violations();
		String title = check.required("title", input.title(), Opportunity.TITLE_MAX_LENGTH);
		if (input.companyId() == null) {
			check.add("companyId", "required", "Este campo es obligatorio.");
		}
		else if (!companies.exists(input.companyId())) {
			check.add("companyId", "opportunity.company.invalid", "La empresa no existe.");
		}
		else if (input.contactId() != null && !companies.hasContact(input.companyId(), input.contactId())) {
			check.add("contactId", "opportunity.contact.invalid", "El contacto no es de esa empresa.");
		}
		if (input.amount() == null) {
			check.add("amount", "required", "Este campo es obligatorio.");
		}
		else {
			check.amount("amount", input.amount());
		}
		if (input.probability() != null && (input.probability() < 0 || input.probability() > 100)) {
			check.add("probability", "opportunity.probability.invalid", "Tiene que estar entre 0 y 100.");
		}
		if (input.expectedCloseDate() == null) {
			check.add("expectedCloseDate", "required", "Este campo es obligatorio.");
		}
		if (input.ownerId() == null || input.ownerId().isBlank()) {
			check.add("ownerId", "required", "Este campo es obligatorio.");
		}
		else if (users.find(input.ownerId()).isEmpty()) {
			check.add("ownerId", "opportunity.owner.invalid", "El responsable no es un usuario de la empresa.");
		}
		OpportunityStage stage = input.stageId() == null ? null : stages.byId().get(input.stageId());
		if (stage == null) {
			check.add("stageId", "opportunity.stage.invalid", "La etapa no existe.");
		}
		String description = check.optional("description", input.description(), Opportunity.DESCRIPTION_MAX_LENGTH);
		check.throwIfAny();
		int probability = input.probability() == null ? stage.probability() : input.probability();
		return new Valid(new Details(title, input.companyId(), input.contactId(), input.amount(),
				input.expectedCloseDate(), input.ownerId(), stage.id(), description), probability);
	}

	/** Busca por título, o por las empresas cuyo nombre o NIF contiene el texto; sin distinguir mayúsculas. */
	private static Specification<Opportunity> matching(String query, List<UUID> companyIds) {
		String escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
		String title = "%" + escaped.toLowerCase(Locale.ROOT) + "%";
		return (root, criteria, cb) -> companyIds.isEmpty() ? cb.like(cb.lower(root.get("title")), title, '\\')
				: cb.or(cb.like(cb.lower(root.get("title")), title, '\\'), root.get("companyId").in(companyIds));
	}

	record Valid(Details details, int probability) {
	}

	/** Qué oportunidades lista: abiertas (por defecto), ganadas, perdidas o todas. */
	public enum StatusFilter {

		OPEN("open"), WON("won"), LOST("lost"), ALL("all");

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

		Specification<Opportunity> matching() {
			return switch (this) {
				case ALL -> Specification.unrestricted();
				default -> (root, criteria, cb) -> cb.equal(root.get("status"), parameter);
			};
		}

	}

	public record Filter(StatusFilter status, String query, UUID stageId, UUID companyId, String ownerId) {
	}

	/**
	 * Una oportunidad tal como llega, sin validar.
	 * @param amount en euros, sin impuestos
	 * @param probability {@code null} para tomar la de la etapa
	 */
	public record OpportunityInput(String title, UUID companyId, UUID contactId, BigDecimal amount, Integer probability,
			LocalDate expectedCloseDate, String ownerId, UUID stageId, String description) {
	}

	/** @param weightedAmount en céntimos ya redondeados */
	public record Figures(long count, BigDecimal amount, BigDecimal weightedAmount) {

		static final Figures EMPTY = new Figures(0, BigDecimal.ZERO, BigDecimal.ZERO);

	}

	public record StageSummary(UUID stageId, String stageName, Figures figures) {
	}

	public record Summary(List<StageSummary> stages, Figures open, Figures wonThisMonth, Figures lostThisMonth) {
	}

	public record Names(Map<UUID, String> companies, Map<UUID, String> contacts, Map<String, String> owners,
			Map<UUID, String> stages) {
	}

}
