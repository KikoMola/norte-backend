package com.norte.catalog.application;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.norte.catalog.domain.ProductFamily;
import com.norte.catalog.domain.ProductFamilyRepository;
import com.norte.catalog.domain.ProductFamilyRepository.FamilyCount;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.StaleVersionException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Familias de productos (paso 3.2). Se cambian todas a la vez, como las etapas del embudo. */
@Service
public class ProductFamilyService {

	static final int MAX_FAMILIES = 200;

	private final ProductFamilyRepository families;

	ProductFamilyService(ProductFamilyRepository families) {
		this.families = families;
	}

	@Transactional(readOnly = true)
	public List<ProductFamily> list() {
		return families.findAllOrdered();
	}

	@Transactional(readOnly = true)
	public Map<UUID, Long> productCounts() {
		return families.productCounts().stream().collect(Collectors.toMap(FamilyCount::getId, FamilyCount::getCount));
	}

	/** Versión de la lista, para {@code If-Match}: cambia si cambia cualquier familia. */
	public static long versionOf(List<ProductFamily> list) {
		return Integer.toUnsignedLong(Objects.hash(list.stream().map(family -> family.id() + "|" + family.name()).toList()));
	}

	/** Renombra las que traen id, crea las que no y borra las que faltan, si nadie las usa. */
	@Transactional
	public List<ProductFamily> replace(List<FamilyInput> input, long expectedVersion) {
		List<ProductFamily> current = list();
		StaleVersionException.check(expectedVersion, versionOf(current));
		Map<UUID, ProductFamily> byId = current.stream()
			.collect(Collectors.toMap(ProductFamily::id, Function.identity()));
		validate(input, byId.keySet());

		Set<UUID> kept = input.stream().map(FamilyInput::id).filter(Objects::nonNull).collect(Collectors.toSet());
		Map<UUID, Long> counts = productCounts();
		for (ProductFamily family : current) {
			if (!kept.contains(family.id())) {
				if (counts.containsKey(family.id()) || families.ruleCount(family.id()) > 0) {
					throw new ConflictException("product_family.in_use",
							"La familia «" + family.name() + "» tiene productos o reglas de tarifa: cámbialos antes");
				}
				families.delete(family);
			}
		}
		families.flush();
		for (FamilyInput item : input) {
			String name = item.name().strip();
			if (item.id() == null) {
				families.save(ProductFamily.create(TenantContext.requireTenantId(), name));
			}
			else {
				byId.get(item.id()).rename(name);
			}
		}
		families.flush();
		return list();
	}

	private static void validate(List<FamilyInput> input, Set<UUID> known) {
		var check = new Violations();
		if (input.size() > MAX_FAMILIES) {
			check.add("items", "product_family.count", "Como mucho " + MAX_FAMILIES + " familias.");
		}
		var names = new HashSet<String>();
		var ids = new HashSet<UUID>();
		for (int i = 0; i < input.size(); i++) {
			FamilyInput item = input.get(i);
			String field = "items[" + i + "]";
			String name = check.required(field + ".name", item.name(), ProductFamily.NAME_MAX_LENGTH);
			if (name != null && !names.add(name.toLowerCase(Locale.ROOT))) {
				check.add(field + ".name", "product_family.name.duplicate", "Ya hay otra familia con ese nombre.");
			}
			if (item.id() != null && (!known.contains(item.id()) || !ids.add(item.id()))) {
				check.add(field + ".id", "product_family.unknown", "La familia no existe o está repetida.");
			}
		}
		check.throwIfAny();
	}

	/** Una familia tal como llega; sin id, nueva. */
	public record FamilyInput(UUID id, String name) {
	}

}
