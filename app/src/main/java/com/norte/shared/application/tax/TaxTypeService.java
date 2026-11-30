package com.norte.shared.application.tax;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.norte.shared.application.TenantContext;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;
import com.norte.shared.domain.tax.TaxRatePeriod;
import com.norte.shared.domain.tax.TaxRatePeriod.Rate;
import com.norte.shared.domain.tax.TaxRatePeriodRepository;
import com.norte.shared.domain.tax.TaxType;
import com.norte.shared.domain.tax.TaxType.Kind;
import com.norte.shared.domain.tax.TaxTypeRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tipos impositivos del tenant con sus tramos de vigencia (paso 1.12). Un tipo y sus tramos se guardan juntos: cambiar
 * un tramo sube la versión del tipo, que es la que viaja en el ETag.
 */
@Service
public class TaxTypeService {

	public static final int MAX_RATES = 20;

	private static final UUID NO_TYPE = new UUID(0, 0);

	private final TaxTypeRepository types;

	private final TaxRatePeriodRepository rates;

	private final Clock clock;

	TaxTypeService(TaxTypeRepository types, TaxRatePeriodRepository rates, Clock clock) {
		this.types = types;
		this.rates = rates;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<TaxTypeView> list() {
		List<TaxType> all = types.findAllOrdered();
		Map<UUID, List<Rate>> byType = rates.findByTaxTypeIdIn(all.stream().map(TaxType::id).toList())
			.stream()
			.collect(Collectors.groupingBy(TaxRatePeriod::taxTypeId,
					Collectors.mapping(TaxRatePeriod::toRate, Collectors.toList())));
		return all.stream().map(type -> view(type, byType.getOrDefault(type.id(), List.of()))).toList();
	}

	@Transactional(readOnly = true)
	public TaxTypeView get(UUID id) {
		return view(find(id));
	}

	@Transactional
	public TaxTypeView create(TaxTypeInput input) {
		Validated valid = validate(input, Optional.empty(), NO_TYPE);
		TaxType created = TaxType.create(TenantContext.requireTenantId(), valid.kind(), valid.name(), clock.instant());
		applyDefault(created, valid.byDefault());
		// Se sigue con la instancia que devuelve el repositorio: con un id ya asignado puede ser una copia gestionada.
		TaxType type = types.saveAndFlush(created);
		replaceRates(type, valid.rates());
		return view(type);
	}

	@Transactional
	public TaxTypeView update(UUID id, TaxTypeInput input, long expectedVersion) {
		TaxType type = find(id);
		Validated valid = validate(input, Optional.of(type.kind()), type.id());
		StaleVersionException.check(expectedVersion, type.version());
		// Primero el «por defecto»: su consulta vacía la sesión y, si el tipo ya estuviera cambiado, subiría su versión
		// dos veces en una sola edición.
		applyDefault(type, valid.byDefault());
		type.rename(valid.name(), clock.instant());
		type = types.saveAndFlush(type);
		replaceRates(type, valid.rates());
		return view(type);
	}

	/** Tramo vigente el día {@code date} de un tipo; vacío si aún no rige ninguno. */
	@Transactional(readOnly = true)
	public Optional<Rate> rateOn(UUID taxTypeId, LocalDate date) {
		return Rate.inEffect(ratesOf(find(taxTypeId)), date);
	}

	@Transactional(readOnly = true)
	public boolean exists(UUID taxTypeId, Kind kind) {
		return types.findById(taxTypeId).filter(type -> type.kind() == kind).isPresent();
	}

	@Transactional(readOnly = true)
	public Optional<TaxType> defaultOf(Kind kind) {
		return types.findDefault(kind.code());
	}

	private TaxType find(UUID id) {
		return types.findById(id)
			.orElseThrow(() -> new NotFoundException("tax_type.not_found", "No existe el tipo impositivo"));
	}

	/**
	 * Solo uno por defecto en cada clase: si este pasa a serlo, el anterior deja de serlo y se escribe antes, porque el
	 * índice único lo comprueba fila a fila. El propio tipo lo guarda quien llama.
	 */
	private void applyDefault(TaxType type, boolean byDefault) {
		if (byDefault) {
			types.findDefault(type.kind().code()).filter(current -> !current.id().equals(type.id())).ifPresent(current -> {
				current.setDefault(false);
				types.saveAndFlush(current);
			});
		}
		type.setDefault(byDefault);
	}

	/** Borra los tramos y escribe los nuevos; el flush intermedio evita chocar con la clave (tipo, fecha). */
	private void replaceRates(TaxType type, List<Rate> newRates) {
		List<TaxRatePeriod> current = rates.findByTaxTypeId(type.id());
		List<Rate> currentRates = current.stream().map(TaxRatePeriod::toRate).toList();
		if (sorted(currentRates).equals(sorted(newRates))) {
			return;
		}
		rates.deleteAll(current);
		rates.flush();
		rates.saveAllAndFlush(newRates.stream().map(rate -> new TaxRatePeriod(type.tenantId(), type.id(), rate)).toList());
	}

	private List<Rate> ratesOf(TaxType type) {
		return rates.findByTaxTypeId(type.id()).stream().map(TaxRatePeriod::toRate).toList();
	}

	private TaxTypeView view(TaxType type) {
		return view(type, ratesOf(type));
	}

	private TaxTypeView view(TaxType type, List<Rate> typeRates) {
		List<Rate> ordered = sorted(typeRates);
		return new TaxTypeView(type, ordered, Rate.inEffect(ordered, LocalDate.now(clock)));
	}

	/** Del más reciente al más antiguo. */
	private static List<Rate> sorted(List<Rate> typeRates) {
		return typeRates.stream().sorted(Comparator.comparing(Rate::validFrom).reversed()).toList();
	}

	private Validated validate(TaxTypeInput input, Optional<Kind> existing, UUID excludeId) {
		var check = new Violations();
		Kind kind = existing.orElse(null);
		Optional<Kind> requested = Optional.ofNullable(input.kind()).flatMap(Kind::fromCode);
		if (requested.isEmpty()) {
			check.add("kind", "tax_type.kind.invalid", "La clase tiene que ser vat o withholding.");
		}
		else if (existing.isPresent() && existing.get() != requested.get()) {
			check.add("kind", "tax_type.kind.immutable", "La clase de un tipo impositivo no se puede cambiar.");
		}
		else {
			kind = requested.get();
		}

		String name = check.required("name", input.name(), TaxType.NAME_MAX_LENGTH);
		if (name != null && types.existsByNameIgnoreCaseExcept(name, excludeId)) {
			check.add("name", "tax_type.name.duplicate", "Ya hay un tipo impositivo con ese nombre.");
		}

		List<RateInput> rateInputs = input.rates() == null ? List.of() : input.rates();
		if (rateInputs.isEmpty() || rateInputs.size() > MAX_RATES) {
			check.add("rates", "tax_type.rates.size", "Tiene que tener entre 1 y " + MAX_RATES + " tramos.");
		}
		var parsed = new ArrayList<Rate>();
		var dates = new HashSet<LocalDate>();
		for (int i = 0; i < rateInputs.size(); i++) {
			RateInput rate = rateInputs.get(i);
			String field = "rates[" + i + "]";
			if (rate.validFrom() == null) {
				check.add(field + ".validFrom", "required", "Este campo es obligatorio.");
			}
			else if (!dates.add(rate.validFrom())) {
				check.add(field + ".validFrom", "tax_rate.valid_from.duplicate", "Ya hay un tramo que empieza ese día.");
			}
			Optional<Percentage> value = percentage(check, field + ".rate", rate.rate(), true);
			Optional<Percentage> surcharge = percentage(check, field + ".equivalenceSurcharge",
					rate.equivalenceSurcharge(), false);
			if (surcharge.isPresent() && kind == Kind.WITHHOLDING) {
				check.add(field + ".equivalenceSurcharge", "tax_rate.surcharge.not_vat",
						"Solo los tipos de IVA llevan recargo de equivalencia.");
			}
			if (rate.validFrom() != null && value.isPresent()) {
				parsed.add(new Rate(rate.validFrom(), value.get(), surcharge));
			}
		}
		check.throwIfAny();
		return new Validated(kind, name, Boolean.TRUE.equals(input.isDefault()), List.copyOf(parsed));
	}

	private static Optional<Percentage> percentage(Violations check, String field, String value, boolean required) {
		if (value == null || value.isBlank()) {
			if (required) {
				check.add(field, "required", "Este campo es obligatorio.");
			}
			return Optional.empty();
		}
		try {
			return Optional.of(new Percentage(new BigDecimal(value.strip())));
		}
		catch (IllegalArgumentException ex) {
			check.add(field, "rate.invalid", "Tiene que ser un porcentaje entre 0 y 100 con hasta 4 decimales.");
			return Optional.empty();
		}
	}

	private record Validated(Kind kind, String name, boolean byDefault, List<Rate> rates) {
	}

	/** Un tipo tal como llega, sin validar. {@code kind} es el código del contrato. */
	public record TaxTypeInput(String kind, String name, Boolean isDefault, List<RateInput> rates) {
	}

	/** Un tramo tal como llega; los porcentajes, como texto decimal. */
	public record RateInput(LocalDate validFrom, String rate, String equivalenceSurcharge) {
	}

	/** Tipo con sus tramos (del más reciente al más antiguo) y el vigente hoy. */
	public record TaxTypeView(TaxType type, List<Rate> rates, Optional<Rate> current) {
	}

}
