package com.norte.crm.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.norte.crm.domain.OpportunityRepository;
import com.norte.crm.domain.OpportunityStage;
import com.norte.crm.domain.OpportunityStageRepository;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.StaleVersionException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Etapas del embudo de cada tenant (paso 2.5). Se cambian todas a la vez, como una lista ordenada; su versión, para
 * {@code If-Match}, es un resumen de su contenido.
 */
@Service
public class OpportunityStageService {

	static final String IN_USE = "opportunity_stage.in_use";

	/** Las del alta de tenant: un embudo de venta B2B típico. */
	static final List<StageInput> INITIAL = List.of(new StageInput(null, "Calificación", 10),
			new StageInput(null, "Propuesta enviada", 30), new StageInput(null, "Negociación", 60),
			new StageInput(null, "Pendiente de firma", 80));

	private final OpportunityStageRepository stages;

	private final OpportunityRepository opportunities;

	OpportunityStageService(OpportunityStageRepository stages, OpportunityRepository opportunities) {
		this.stages = stages;
		this.opportunities = opportunities;
	}

	@Transactional(readOnly = true)
	public List<OpportunityStage> list() {
		return stages.findAllByOrderByPositionAsc();
	}

	@Transactional(readOnly = true)
	public Map<UUID, OpportunityStage> byId() {
		return list().stream().collect(Collectors.toMap(OpportunityStage::id, Function.identity()));
	}

	@Transactional(readOnly = true)
	public long openCount(UUID stageId) {
		return opportunities.countOpenInStage(stageId);
	}

	/** Versión de la lista: cambia si cambia cualquier etapa, su orden o cuántas hay. */
	public static long versionOf(List<OpportunityStage> list) {
		int hash = Objects.hash(list.stream().map(stage -> stage.id() + "|" + stage.name() + "|" + stage.probability()).toList());
		return Integer.toUnsignedLong(hash);
	}

	/** Si no hay ninguna, crea las iniciales (alta de tenant). */
	@Transactional
	public void seedIfEmpty() {
		if (stages.count() == 0) {
			UUID tenantId = TenantContext.requireTenantId();
			for (int i = 0; i < INITIAL.size(); i++) {
				StageInput input = INITIAL.get(i);
				stages.save(OpportunityStage.create(tenantId, input.name(), input.probability(), i));
			}
		}
	}

	/**
	 * Sustituye la lista: renombra las que traen id, crea las que no y borra las que faltan. Una etapa con oportunidades
	 * abiertas no se borra; sus cerradas pasan a la etapa anterior que queda (o a la primera).
	 */
	@Transactional
	public List<OpportunityStage> replace(List<StageInput> input, long expectedVersion) {
		List<OpportunityStage> current = list();
		StaleVersionException.check(expectedVersion, versionOf(current));
		validate(input, current);

		Map<UUID, OpportunityStage> existing = new HashMap<>();
		current.forEach(stage -> existing.put(stage.id(), stage));
		Set<UUID> kept = input.stream().map(StageInput::id).filter(Objects::nonNull).collect(Collectors.toSet());
		for (OpportunityStage stage : current) {
			if (!kept.contains(stage.id()) && opportunities.countOpenInStage(stage.id()) > 0) {
				throw new ConflictException(IN_USE,
						"La etapa «" + stage.name() + "» tiene oportunidades abiertas: muévelas antes de quitarla");
			}
		}

		UUID tenantId = TenantContext.requireTenantId();
		List<OpportunityStage> result = new ArrayList<>();
		for (int position = 0; position < input.size(); position++) {
			StageInput item = input.get(position);
			String name = item.name().strip();
			if (item.id() == null) {
				result.add(stages.save(OpportunityStage.create(tenantId, name, item.probability(), position)));
			}
			else {
				OpportunityStage stage = existing.get(item.id());
				stage.change(name, item.probability(), position);
				result.add(stage);
			}
		}
		stages.flush();

		for (int index = 0; index < current.size(); index++) {
			OpportunityStage removed = current.get(index);
			if (!kept.contains(removed.id())) {
				opportunities.moveClosed(removed.id(), heir(current, index, kept, result).id());
				stages.delete(removed);
			}
		}
		stages.flush();
		return result;
	}

	/** La etapa anterior que sigue en la lista; si no hay, la primera de la lista nueva. */
	private static OpportunityStage heir(List<OpportunityStage> current, int index, Set<UUID> kept,
			List<OpportunityStage> result) {
		for (int i = index - 1; i >= 0; i--) {
			if (kept.contains(current.get(i).id())) {
				return current.get(i);
			}
		}
		return result.getFirst();
	}

	private static void validate(List<StageInput> input, List<OpportunityStage> current) {
		var check = new Violations();
		if (input.isEmpty() || input.size() > OpportunityStage.MAX_STAGES) {
			check.add("items", "opportunity_stage.count", "Tiene que haber entre 1 y 12 etapas.");
		}
		Set<UUID> known = current.stream().map(OpportunityStage::id).collect(Collectors.toSet());
		Set<String> names = new HashSet<>();
		Set<UUID> ids = new HashSet<>();
		for (int i = 0; i < input.size(); i++) {
			StageInput item = input.get(i);
			String field = "items[" + i + "]";
			String name = check.required(field + ".name", item.name(), OpportunityStage.NAME_MAX_LENGTH);
			if (name != null && !names.add(name.toLowerCase(Locale.ROOT))) {
				check.add(field + ".name", "opportunity_stage.name.duplicate", "Ya hay otra etapa con ese nombre.");
			}
			if (item.probability() < 0 || item.probability() > 100) {
				check.add(field + ".probability", "opportunity.probability.invalid", "Tiene que estar entre 0 y 100.");
			}
			if (item.id() != null && (!known.contains(item.id()) || !ids.add(item.id()))) {
				check.add(field + ".id", "opportunity_stage.unknown", "La etapa no existe o está repetida.");
			}
		}
		check.throwIfAny();
	}

	/** Una etapa tal como llega; sin id, nueva. */
	public record StageInput(UUID id, String name, int probability) {
	}

}
