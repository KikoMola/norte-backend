package com.norte.catalog.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

import com.norte.catalog.domain.Product;
import com.norte.catalog.domain.Product.Details;
import com.norte.catalog.domain.Product.Kind;
import com.norte.catalog.domain.Product.Unit;
import com.norte.catalog.domain.ProductFamilyRepository;
import com.norte.catalog.domain.ProductRepository;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.audit.History;
import com.norte.shared.application.tax.TaxTypeService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;
import com.norte.shared.domain.tax.TaxType;
import org.hibernate.exception.ConstraintViolationException;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Catálogo de productos y servicios (paso 1.11). */
@Service
public class ProductService {

	static final String DUPLICATE_REFERENCE = "product.reference.duplicate";

	static final String REFERENCE_UNIQUE_CONSTRAINT = "product_reference_uk";

	/** Por nombre y, para que el cursor sea estable, por id. */
	public static final Sort ORDER = Sort.by(Sort.Order.asc("name"), Sort.Order.asc("id"));

	private final ProductRepository products;

	private final ProductFamilyRepository families;

	private final TaxTypeService taxTypes;

	private final Clock clock;

	private final History history;

	ProductService(ProductRepository products, ProductFamilyRepository families, TaxTypeService taxTypes, Clock clock,
			History history) {
		this.products = products;
		this.families = families;
		this.taxTypes = taxTypes;
		this.clock = clock;
		this.history = history;
	}

	@Transactional(readOnly = true)
	public Window<Product> list(String query, Status status, int limit, ScrollPosition position) {
		Specification<Product> spec = status.matching();
		if (query != null && !query.isBlank()) {
			spec = spec.and(matching(query.strip()));
		}
		return products.findBy(spec, q -> q.sortBy(ORDER).limit(limit).scroll(position));
	}

	@Transactional(readOnly = true)
	public Product get(UUID id) {
		return products.findById(id)
			.orElseThrow(() -> new NotFoundException("product.not_found", "No existe el producto"));
	}

	@Transactional
	public Product create(ProductInput input) {
		Details details = validate(input);
		if (products.existsByReference(details.reference())) {
			throw duplicateReference();
		}
		return saveFlushing(Product.create(TenantContext.requireTenantId(), details, clock.instant()));
	}

	@Transactional
	public Product update(UUID id, ProductInput input, long expectedVersion) {
		Details details = validate(input);
		Product product = get(id);
		StaleVersionException.check(expectedVersion, product.version());
		if (products.existsByReferenceAndIdNot(details.reference(), id)) {
			throw duplicateReference();
		}
		product.update(details, clock.instant());
		return saveFlushing(product);
	}

	@Transactional(readOnly = true)
	public History.Page history(UUID id, OptionalLong before, int limit) {
		get(id);
		return history.of(Product.class, id, before, limit, ProductService::historyFields);
	}

	/** Campos del producto que se enseñan en su historial, con los nombres del contrato. */
	static Map<String, String> historyFields(Product product) {
		Details details = product.details();
		var fields = new LinkedHashMap<String, String>();
		fields.put("kind", details.kind().code());
		fields.put("reference", details.reference());
		fields.put("name", details.name());
		fields.put("description", details.description());
		fields.put("unit", details.unit().code());
		fields.put("unitPrice", details.unitPrice().stripTrailingZeros().toPlainString());
		fields.put("archived", String.valueOf(details.archived()));
		return fields;
	}

	/** Todas las reglas a la vez, para que el usuario vea todos sus errores en un solo intento. */
	Details validate(ProductInput input) {
		var check = new Violations();
		Optional<Kind> kind = Optional.ofNullable(input.kind()).flatMap(Kind::fromCode);
		if (kind.isEmpty()) {
			check.add("kind", "product.kind.invalid", "Tiene que ser product o service.");
		}
		String reference = check.required("reference", input.reference(), Product.REFERENCE_MAX_LENGTH);
		String name = check.required("name", input.name(), Product.NAME_MAX_LENGTH);
		String description = check.optional("description", input.description(), Product.DESCRIPTION_MAX_LENGTH);
		Optional<Unit> unit = Optional.ofNullable(input.unit()).flatMap(Unit::fromCode);
		if (unit.isEmpty()) {
			check.add("unit", "product.unit.invalid", "La unidad no es una de las admitidas.");
		}
		BigDecimal price = input.unitPrice();
		if (price == null) {
			check.add("unitPrice", "required", "Este campo es obligatorio.");
		}
		else {
			check.amount("unitPrice", price);
		}
		if (input.taxTypeId() == null) {
			check.add("taxTypeId", "required", "Este campo es obligatorio.");
		}
		else if (!taxTypes.exists(input.taxTypeId(), TaxType.Kind.VAT)) {
			check.add("taxTypeId", "product.tax_type.invalid", "Tiene que ser un tipo de IVA de este tenant.");
		}
		if (input.familyId() != null && !families.existsById(input.familyId())) {
			check.add("familyId", "product_family.unknown", "La familia no existe.");
		}
		check.throwIfAny();
		return new Details(kind.orElseThrow(), reference.toUpperCase(Locale.ROOT), name, description, unit.orElseThrow(),
				price, input.taxTypeId(), input.familyId(), input.archived());
	}

	private Product saveFlushing(Product product) {
		try {
			return products.saveAndFlush(product);
		}
		catch (DataIntegrityViolationException ex) {
			// Dos altas o ediciones simultáneas con la misma referencia: la restricción única decide.
			if (ex.getCause() instanceof ConstraintViolationException violation
					&& REFERENCE_UNIQUE_CONSTRAINT.equals(violation.getConstraintName())) {
				throw duplicateReference();
			}
			throw ex;
		}
	}

	/** Busca por nombre o referencia sin distinguir mayúsculas; los comodines de LIKE del texto se escapan. */
	private static Specification<Product> matching(String query) {
		String escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
		String name = "%" + escaped.toLowerCase(Locale.ROOT) + "%";
		String reference = "%" + escaped.toUpperCase(Locale.ROOT) + "%";
		return (root, criteria, cb) -> cb.or(cb.like(cb.lower(root.get("name")), name, '\\'),
				cb.like(root.get("reference"), reference, '\\'));
	}

	private static ConflictException duplicateReference() {
		return new ConflictException(DUPLICATE_REFERENCE, "Ya existe un producto con esa referencia");
	}

	/** Qué productos lista: activos (por defecto), archivados o todos. */
	public enum Status {

		ACTIVE("active"), ARCHIVED("archived"), ALL("all");

		private final String parameter;

		Status(String parameter) {
			this.parameter = parameter;
		}

		public static Optional<Status> fromParameter(String parameter) {
			for (Status status : values()) {
				if (status.parameter.equals(parameter)) {
					return Optional.of(status);
				}
			}
			return Optional.empty();
		}

		Specification<Product> matching() {
			return switch (this) {
				case ACTIVE -> (root, criteria, cb) -> cb.isFalse(root.get("archived"));
				case ARCHIVED -> (root, criteria, cb) -> cb.isTrue(root.get("archived"));
				case ALL -> Specification.unrestricted();
			};
		}

	}

	/**
	 * Un producto tal como llega, sin validar.
	 * @param unitPrice en euros, sin impuestos
	 */
	public record ProductInput(String kind, String reference, String name, String description, String unit,
			BigDecimal unitPrice, UUID taxTypeId, UUID familyId, boolean archived) {
	}

}
