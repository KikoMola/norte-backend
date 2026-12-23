package com.norte.catalog.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.OptimisticLock;

/**
 * Tarifa de venta (paso 3.2): cuánto paga un grupo de clientes. Para cada producto manda su regla; si no tiene, la de su
 * familia; y si tampoco, el descuento general.
 */
@Entity
@Table(schema = "catalog", name = "price_list")
public class PriceList {

	public static final int NAME_MAX_LENGTH = 100;

	public static final int MAX_RULES = 1000;

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, length = NAME_MAX_LENGTH)
	private String name;

	@Column(nullable = false, precision = 7, scale = 4)
	private BigDecimal discount;

	@Version
	private Long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
	@OptimisticLock(excluded = true)
	@JoinColumn(name = "price_list_id", nullable = false, updatable = false)
	@OrderBy("position")
	private List<PriceListRule> rules = new ArrayList<>();

	protected PriceList() {
	}

	public static PriceList create(UUID tenantId, String name, Percentage discount, List<Rule> rules, Instant now) {
		var list = new PriceList();
		list.id = UUID.randomUUID();
		list.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		list.createdAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
		list.update(name, discount, rules, now);
		return list;
	}

	public void update(String name, Percentage discount, List<Rule> rules, Instant now) {
		this.name = Objects.requireNonNull(name, "name");
		this.discount = discount.value();
		this.rules.clear();
		for (int i = 0; i < rules.size(); i++) {
			this.rules.add(new PriceListRule(tenantId, i, rules.get(i)));
		}
		this.updatedAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
	}

	/** Precio y descuento de un producto para los clientes de esta tarifa. */
	public Price priceOf(UUID productId, UUID familyId, Money catalogPrice) {
		Optional<Rule> rule = rules().stream()
			.filter(candidate -> productId.equals(candidate.productId()))
			.findFirst()
			.or(() -> rules().stream()
				.filter(candidate -> familyId != null && familyId.equals(candidate.familyId()))
				.findFirst());
		return rule
			.map(found -> found.unitPrice() != null ? new Price(found.unitPrice(), Percentage.ZERO)
					: new Price(catalogPrice, found.discount()))
			.orElseGet(() -> new Price(catalogPrice, discount()));
	}

	public UUID id() {
		return id;
	}

	public UUID tenantId() {
		return tenantId;
	}

	public String name() {
		return name;
	}

	public Percentage discount() {
		return new Percentage(discount);
	}

	public List<Rule> rules() {
		return rules.stream().sorted(Comparator.comparingInt(PriceListRule::position)).map(PriceListRule::toRule).toList();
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

	/** De un producto (precio fijo o descuento) o de una familia (descuento). Lo que no aplica es {@code null}. */
	public record Rule(UUID productId, UUID familyId, Money unitPrice, Percentage discount) {

		public Rule {
			if ((productId == null) == (familyId == null)) {
				throw new IllegalArgumentException("A rule is for a product or for a family");
			}
			if ((unitPrice == null) == (discount == null)) {
				throw new IllegalArgumentException("A rule sets a price or a discount");
			}
			if (familyId != null && unitPrice != null) {
				throw new IllegalArgumentException("A family rule can only be a discount");
			}
		}

	}

	/** Precio unitario sin impuestos y descuento que se le aplica en la línea. */
	public record Price(Money unitPrice, Percentage discount) {
	}

}
