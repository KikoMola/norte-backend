package com.norte.crm.api;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import com.norte.contract.api.OpportunitiesApi;
import com.norte.contract.model.AuditEventPageDto;
import com.norte.contract.model.MoneyDto;
import com.norte.contract.model.OpportunityDto;
import com.norte.contract.model.OpportunityFiguresDto;
import com.norte.contract.model.OpportunityInputDto;
import com.norte.contract.model.OpportunityLossDto;
import com.norte.contract.model.OpportunityLossReasonDto;
import com.norte.contract.model.OpportunityMoveDto;
import com.norte.contract.model.OpportunityPageDto;
import com.norte.contract.model.OpportunityStageDto;
import com.norte.contract.model.OpportunityStageFiguresDto;
import com.norte.contract.model.OpportunityStageListDto;
import com.norte.contract.model.OpportunityStageListInputDto;
import com.norte.contract.model.OpportunityStatusDto;
import com.norte.contract.model.OpportunitySummaryDto;
import com.norte.contract.model.OpportunityWinDto;
import com.norte.contract.model.PageInfoDto;
import com.norte.crm.application.OpportunityService;
import com.norte.crm.application.OpportunityService.Figures;
import com.norte.crm.application.OpportunityService.Filter;
import com.norte.crm.application.OpportunityService.Names;
import com.norte.crm.application.OpportunityService.OpportunityInput;
import com.norte.crm.application.OpportunityService.StatusFilter;
import com.norte.crm.application.OpportunityService.Summary;
import com.norte.crm.application.OpportunityStageService;
import com.norte.crm.application.OpportunityStageService.StageInput;
import com.norte.crm.domain.Opportunity;
import com.norte.crm.domain.Opportunity.LossReason;
import com.norte.crm.domain.OpportunityStage;
import com.norte.shared.api.AuditEvents;
import com.norte.shared.api.ETags;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.error.ValidationException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.data.domain.KeysetScrollPosition;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Oportunidades, embudo y etapas (paso 2.5). Todo exige el módulo {@code crm}. */
@RestController
class OpportunitiesController implements OpportunitiesApi {

	private static final String PATH = "/api/v1/opportunities/";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final OpportunityService opportunities;

	private final OpportunityStageService stages;

	OpportunitiesController(OpportunityService opportunities, OpportunityStageService stages) {
		this.opportunities = opportunities;
		this.stages = stages;
	}

	@Override
	@RequiresPermission(Permission.OPPORTUNITY_READ)
	public ResponseEntity<OpportunityPageDto> listOpportunities(String cursor, Integer limit, String q, String status,
			UUID stageId, UUID companyId, String ownerId) {
		StatusFilter filter = StatusFilter.fromParameter(status == null ? "open" : status)
			.orElseThrow(() -> new InvalidParameterException("Filtro no admitido: " + status));
		Window<Opportunity> window = opportunities.list(new Filter(filter, q, stageId, companyId, ownerId),
				limit == null ? 25 : limit, decode(cursor));
		Names names = opportunities.names(window.getContent());

		var pageInfo = new PageInfoDto(window.hasNext());
		if (window.hasNext() && !window.isEmpty()) {
			pageInfo.setNextCursor(encode((KeysetScrollPosition) window.positionAt(window.size() - 1)));
		}
		return ResponseEntity.ok(new OpportunityPageDto(
				window.getContent().stream().map(opportunity -> toDto(opportunity, names)).toList(), pageInfo));
	}

	@Override
	@RequiresPermission(Permission.OPPORTUNITY_EDIT)
	public ResponseEntity<OpportunityDto> createOpportunity(OpportunityInputDto body, UUID idempotencyKey) {
		Opportunity opportunity = opportunities.create(toInput(body));
		return ResponseEntity.created(URI.create(PATH + opportunity.id()))
			.eTag(ETags.of(opportunity.version()))
			.body(toDto(opportunity));
	}

	@Override
	@RequiresPermission(Permission.OPPORTUNITY_READ)
	public ResponseEntity<OpportunitySummaryDto> getOpportunitySummary(String ownerId) {
		Summary summary = opportunities.summary(ownerId);
		return ResponseEntity.ok(new OpportunitySummaryDto(summary.stages().stream().map(stage -> {
			Figures figures = stage.figures();
			return new OpportunityStageFiguresDto((int) figures.count(), money(figures.amount()),
					money(figures.weightedAmount()), stage.stageId(), stage.stageName());
		}).toList(), figures(summary.open()), figures(summary.wonThisMonth()), figures(summary.lostThisMonth())));
	}

	@Override
	@RequiresPermission(Permission.OPPORTUNITY_READ)
	public ResponseEntity<OpportunityDto> getOpportunity(UUID opportunityId) {
		return respond(opportunities.get(opportunityId));
	}

	@Override
	@RequiresPermission(Permission.OPPORTUNITY_EDIT)
	public ResponseEntity<OpportunityDto> updateOpportunity(String ifMatch, UUID opportunityId,
			OpportunityInputDto body) {
		return respond(opportunities.update(opportunityId, toInput(body), ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.OPPORTUNITY_EDIT)
	public ResponseEntity<OpportunityDto> moveOpportunity(String ifMatch, UUID opportunityId, OpportunityMoveDto body) {
		return respond(opportunities.move(opportunityId, body.getStageId(), ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.OPPORTUNITY_EDIT)
	public ResponseEntity<OpportunityDto> winOpportunity(String ifMatch, UUID opportunityId, OpportunityWinDto body) {
		return respond(opportunities.win(opportunityId, body == null ? null : body.getNote(), ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.OPPORTUNITY_EDIT)
	public ResponseEntity<OpportunityDto> loseOpportunity(String ifMatch, UUID opportunityId, OpportunityLossDto body) {
		return respond(opportunities.lose(opportunityId, body.getReason() == null ? null : body.getReason().getValue(),
				body.getNote(), ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.OPPORTUNITY_EDIT)
	public ResponseEntity<OpportunityDto> reopenOpportunity(String ifMatch, UUID opportunityId) {
		return respond(opportunities.reopen(opportunityId, ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.OPPORTUNITY_READ)
	public ResponseEntity<AuditEventPageDto> listOpportunityHistory(UUID opportunityId, String cursor, Integer limit) {
		var page = opportunities.history(opportunityId, AuditEvents.before(cursor), limit == null ? 25 : limit);
		return ResponseEntity.ok(AuditEvents.toPage(page));
	}

	@Override
	@RequiresPermission(Permission.OPPORTUNITY_READ)
	public ResponseEntity<OpportunityStageListDto> listOpportunityStages() {
		return stageList(stages.list());
	}

	@Override
	@RequiresPermission(Permission.SETTINGS_EDIT)
	public ResponseEntity<OpportunityStageListDto> replaceOpportunityStages(String ifMatch,
			OpportunityStageListInputDto body) {
		List<StageInput> input = body.getItems()
			.stream()
			.map(item -> new StageInput(item.getId(), item.getName(),
					item.getProbability() == null ? -1 : item.getProbability()))
			.toList();
		return stageList(stages.replace(input, ETags.parse(ifMatch)));
	}

	private ResponseEntity<OpportunityStageListDto> stageList(List<OpportunityStage> list) {
		var items = list.stream()
			.map(stage -> new OpportunityStageDto(stage.id(), stage.name(), stage.probability(),
					(int) stages.openCount(stage.id())))
			.toList();
		return ResponseEntity.ok()
			.eTag(ETags.of(OpportunityStageService.versionOf(list)))
			.body(new OpportunityStageListDto(items));
	}

	private ResponseEntity<OpportunityDto> respond(Opportunity opportunity) {
		return ResponseEntity.ok().eTag(ETags.of(opportunity.version())).body(toDto(opportunity));
	}

	private OpportunityDto toDto(Opportunity opportunity) {
		return toDto(opportunity, opportunities.names(List.of(opportunity)));
	}

	static OpportunityDto toDto(Opportunity opportunity, Names names) {
		BigDecimal weighted = OpportunityService
			.weighted(opportunity.amount().multiply(BigDecimal.valueOf(opportunity.probability())));
		var dto = new OpportunityDto(opportunity.id(), opportunity.title(), opportunity.companyId(),
				names.companies().getOrDefault(opportunity.companyId(), ""), money(opportunity.amount()),
				opportunity.probability(), money(weighted), opportunity.expectedCloseDate(), opportunity.ownerId(),
				names.owners().getOrDefault(opportunity.ownerId(), opportunity.ownerId()), opportunity.stageId(),
				names.stages().getOrDefault(opportunity.stageId(), ""),
				OpportunityStatusDto.fromValue(opportunity.status().code()), opportunity.version(),
				opportunity.createdAt().atOffset(ZoneOffset.UTC), opportunity.updatedAt().atOffset(ZoneOffset.UTC));
		opportunity.contactId().ifPresent(contactId -> {
			dto.setContactId(contactId);
			dto.setContactName(names.contacts().get(contactId));
		});
		opportunity.closedAt().ifPresent(closedAt -> dto.setClosedAt(closedAt.atOffset(ZoneOffset.UTC)));
		opportunity.lossReason()
			.map(LossReason::code)
			.map(OpportunityLossReasonDto::fromValue)
			.ifPresent(dto::setLossReason);
		opportunity.closeNote().ifPresent(dto::setCloseNote);
		opportunity.description().ifPresent(dto::setDescription);
		return dto;
	}

	private static OpportunityFiguresDto figures(Figures figures) {
		return new OpportunityFiguresDto((int) figures.count(), money(figures.amount()),
				money(figures.weightedAmount()));
	}

	private static MoneyDto money(BigDecimal amount) {
		return new MoneyDto(Money.of(amount, Money.EUR).toPlainString(), "EUR");
	}

	private static OpportunityInput toInput(OpportunityInputDto body) {
		return new OpportunityInput(body.getTitle(), body.getCompanyId(), body.getContactId(), euros(body.getAmount()),
				body.getProbability(), body.getExpectedCloseDate(), body.getOwnerId(), body.getStageId(),
				body.getDescription());
	}

	/** El importe va en euros; otra moneda es un 422. */
	private static BigDecimal euros(MoneyDto money) {
		if (money == null) {
			return null;
		}
		if (!"EUR".equals(money.getCurrency())) {
			throw ValidationException.of("amount.currency", "currency.unsupported", "El importe va en euros.");
		}
		return new BigDecimal(money.getAmount());
	}

	/** Cursor opaco: JSON en Base64 URL-safe con el cierre previsto y el id de la última fila. */
	static String encode(KeysetScrollPosition position) {
		var payload = new LinkedHashMap<String, Object>();
		payload.put("v", String.valueOf(position.getKeys().get("expectedCloseDate")));
		payload.put("id", String.valueOf(position.getKeys().get("id")));
		return Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(payload));
	}

	/** Sin cursor, primera página. Un cursor manipulado es un 400. */
	static ScrollPosition decode(String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return ScrollPosition.keyset();
		}
		try {
			JsonNode node = JSON.readTree(Base64.getUrlDecoder().decode(cursor));
			var keys = new LinkedHashMap<String, Object>();
			keys.put("expectedCloseDate", LocalDate.parse(node.path("v").asString()));
			keys.put("id", UUID.fromString(node.path("id").asString()));
			return ScrollPosition.forward(keys);
		}
		catch (IllegalArgumentException | java.time.format.DateTimeParseException | JacksonException ex) {
			throw new InvalidParameterException("El cursor no es válido para esta consulta.");
		}
	}

}
