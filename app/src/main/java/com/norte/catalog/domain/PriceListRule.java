package com.norte.catalog.domain;

import java.math.BigDecimal;
import java.util.UUID;

import com.norte.catalog.domain.PriceList.Rule;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Fila de {@link PriceList.Rule}. */
@Entity
@Table(schema = "catalog", name = "price_list_rule")
public class PriceListRule {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false)
	private short position;

	@Column(name = "product_id")
	private UUID productId;

	@Column(name = "family_id")
	private UUID familyId;

	@Column(name = "unit_price", precision = 19, scale = 4)
	private BigDecimal unitPrice;

	@Column(precision = 7, scale = 4)
	private BigDecimal discount;

	protected PriceListRule() {
	}

	PriceListRule(UUID tenantId, int position, Rule rule) {
		this.id = UUID.randomUUID();
		this.tenantId = tenantId;
		this.position = (short) position;
		this.productId = rule.productId();
		this.familyId = rule.familyId();
		this.unitPrice = rule.unitPrice() == null ? null : rule.unitPrice().amount();
		this.discount = rule.discount() == null ? null : rule.discount().value();
	}

	int position() {
		return position;
	}

	Rule toRule() {
		return new Rule(productId, familyId, unitPrice == null ? null : Money.of(unitPrice, Money.EUR),
				discount == null ? null : new Percentage(discount));
	}

}
