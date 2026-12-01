package com.norte.crm.api;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import com.norte.contract.api.ActivitiesApi;
import com.norte.contract.model.ActivityDto;
import com.norte.contract.model.ActivityInputDto;
import com.norte.contract.model.ActivityKindDto;
import com.norte.contract.model.ActivityPageDto;
import com.norte.contract.model.PageInfoDto;
import com.norte.crm.application.ActivityService;
import com.norte.crm.application.ActivityService.ActivityInput;
import com.norte.crm.application.ActivityService.Filter;
import com.norte.crm.application.ActivityService.Names;
import com.norte.crm.application.ActivityService.StatusFilter;
import com.norte.crm.domain.Activity;
import com.norte.shared.api.ETags;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.access.Permission;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.data.domain.KeysetScrollPosition;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Actividades del CRM (paso 2.7). Todo exige el módulo {@code crm}. */
@RestController
class ActivitiesController implements ActivitiesApi {

	private static final String PATH = "/api/v1/activities/";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final ActivityService activities;

	ActivitiesController(ActivityService activities) {
		this.activities = activities;
	}

	@Override
	@RequiresPermission(Permission.ACTIVITY_READ)
	public ResponseEntity<ActivityPageDto> listActivities(String cursor, Integer limit, String status, String ownerId,
			UUID companyId, UUID opportunityId, LocalDate dueFrom, LocalDate dueTo) {
		StatusFilter filter = StatusFilter.fromParameter(status == null ? "pending" : status)
			.orElseThrow(() -> new InvalidParameterException("Filtro no admitido: " + status));
		Window<Activity> window = activities.list(
				new Filter(filter, ownerId, companyId, opportunityId, dueFrom, dueTo), limit == null ? 25 : limit,
				decode(cursor));
		Names names = activities.names(window.getContent());
		var pageInfo = new PageInfoDto(window.hasNext());
		if (window.hasNext() && !window.isEmpty()) {
			pageInfo.setNextCursor(encode((KeysetScrollPosition) window.positionAt(window.size() - 1)));
		}
		return ResponseEntity.ok(new ActivityPageDto(
				window.getContent().stream().map(activity -> toDto(activity, names)).toList(), pageInfo));
	}

	@Override
	@RequiresPermission(Permission.ACTIVITY_EDIT)
	public ResponseEntity<ActivityDto> createActivity(ActivityInputDto body, UUID idempotencyKey) {
		Activity activity = activities.create(toInput(body));
		return ResponseEntity.created(URI.create(PATH + activity.id()))
			.eTag(ETags.of(activity.version()))
			.body(toDto(activity));
	}

	@Override
	@RequiresPermission(Permission.ACTIVITY_READ)
	public ResponseEntity<ActivityDto> getActivity(UUID activityId) {
		return respond(activities.get(activityId));
	}

	@Override
	@RequiresPermission(Permission.ACTIVITY_EDIT)
	public ResponseEntity<ActivityDto> updateActivity(String ifMatch, UUID activityId, ActivityInputDto body) {
		return respond(activities.update(activityId, toInput(body), ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.ACTIVITY_EDIT)
	public ResponseEntity<Void> deleteActivity(String ifMatch, UUID activityId) {
		activities.delete(activityId, ETags.parse(ifMatch));
		return ResponseEntity.noContent().build();
	}

	@Override
	@RequiresPermission(Permission.ACTIVITY_EDIT)
	public ResponseEntity<ActivityDto> completeActivity(String ifMatch, UUID activityId) {
		return respond(activities.complete(activityId, ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.ACTIVITY_EDIT)
	public ResponseEntity<ActivityDto> reopenActivity(String ifMatch, UUID activityId) {
		return respond(activities.reopen(activityId, ETags.parse(ifMatch)));
	}

	private ResponseEntity<ActivityDto> respond(Activity activity) {
		return ResponseEntity.ok().eTag(ETags.of(activity.version())).body(toDto(activity));
	}

	private ActivityDto toDto(Activity activity) {
		return toDto(activity, activities.names(List.of(activity)));
	}

	static ActivityDto toDto(Activity activity, Names names) {
		var dto = new ActivityDto(activity.id(), ActivityKindDto.fromValue(activity.kind().code()), activity.subject(),
				utc(activity.dueAt()), activity.ownerId(),
				names.owners().getOrDefault(activity.ownerId(), activity.ownerId()), activity.done(),
				activity.version(), utc(activity.createdAt()), utc(activity.updatedAt()));
		activity.notes().ifPresent(dto::setNotes);
		activity.remindAt().map(ActivitiesController::utc).ifPresent(dto::setRemindAt);
		activity.reminderSentAt().map(ActivitiesController::utc).ifPresent(dto::setReminderSentAt);
		activity.doneAt().map(ActivitiesController::utc).ifPresent(dto::setDoneAt);
		activity.companyId().ifPresent(id -> {
			dto.setCompanyId(id);
			dto.setCompanyName(names.companies().get(id));
		});
		activity.contactId().ifPresent(id -> {
			dto.setContactId(id);
			dto.setContactName(names.contacts().get(id));
		});
		activity.opportunityId().ifPresent(id -> {
			dto.setOpportunityId(id);
			dto.setOpportunityTitle(names.opportunities().get(id));
		});
		return dto;
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

	private static ActivityInput toInput(ActivityInputDto body) {
		return new ActivityInput(body.getKind() == null ? null : body.getKind().getValue(), body.getSubject(),
				body.getNotes(), body.getDueAt() == null ? null : body.getDueAt().toInstant(),
				body.getRemindAt() == null ? null : body.getRemindAt().toInstant(), body.getOwnerId(),
				body.getCompanyId(), body.getContactId(), body.getOpportunityId());
	}

	/** Cursor opaco: JSON en Base64 URL-safe con la fecha y hora y el id de la última fila. */
	static String encode(KeysetScrollPosition position) {
		var payload = new LinkedHashMap<String, Object>();
		payload.put("v", String.valueOf(position.getKeys().get("dueAt")));
		payload.put("id", String.valueOf(position.getKeys().get("id")));
		return Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(payload));
	}

	static ScrollPosition decode(String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return ScrollPosition.keyset();
		}
		try {
			JsonNode node = JSON.readTree(Base64.getUrlDecoder().decode(cursor));
			var keys = new LinkedHashMap<String, Object>();
			keys.put("dueAt", Instant.parse(node.path("v").asString()));
			keys.put("id", UUID.fromString(node.path("id").asString()));
			return ScrollPosition.forward(keys);
		}
		catch (IllegalArgumentException | java.time.format.DateTimeParseException | JacksonException ex) {
			throw new InvalidParameterException("El cursor no es válido para esta consulta.");
		}
	}

}
