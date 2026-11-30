package com.norte.shared.domain.tax;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.norte.shared.domain.Percentage;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.envers.Audited;

/**
 * Tramo de vigencia de un {@link TaxType}: desde {@code validFrom} rige {@code rate} (y, si es IVA, su recargo de
 * equivalencia) hasta que empieza el tramo siguiente. Una factura toma el tramo vigente en su fecha.
 */
@Entity
@Audited
@Table(schema = "shared", name = "tax_rate")
public class TaxRatePeriod {

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(name = "tax_type_id", nullable = false, updatable = false)
	private UUID taxTypeId;

	@Column(name = "valid_from", nullable = false, updatable = false)
	private LocalDate validFrom;

	@Column(nullable = false, updatable = false, precision = 7, scale = 4)
	private BigDecimal rate;

	@Column(name = "equivalence_surcharge", updatable = false, precision = 7, scale = 4)
	private BigDecimal equivalenceSurcharge;

	protected TaxRatePeriod() {
	}

	public TaxRatePeriod(UUID tenantId, UUID taxTypeId, Rate rate) {
		this.id = UUID.randomUUID();
		this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		this.taxTypeId = Objects.requireNonNull(taxTypeId, "taxTypeId");
		this.validFrom = rate.validFrom();
		this.rate = rate.rate().value();
		this.equivalenceSurcharge = rate.equivalenceSurcharge().map(Percentage::value).orElse(null);
	}

	public UUID taxTypeId() {
		return taxTypeId;
	}

	public Rate toRate() {
		return new Rate(validFrom, new Percentage(rate), Optional.ofNullable(equivalenceSurcharge).map(Percentage::new));
	}

	/**
	 * Valor de un tramo: desde qué día rige, el porcentaje y el recargo de equivalencia (solo IVA).
	 */
	public record Rate(LocalDate validFrom, Percentage rate, Optional<Percentage> equivalenceSurcharge) {

		public Rate {
			Objects.requireNonNull(validFrom, "validFrom");
			Objects.requireNonNull(rate, "rate");
			equivalenceSurcharge = Objects.requireNonNull(equivalenceSurcharge, "equivalenceSurcharge");
		}

		/**
		 * Tramo vigente el día {@code date}: el que empieza más tarde sin pasar de esa fecha. Vacío si todos empiezan
		 * después.
		 */
		public static Optional<Rate> inEffect(List<Rate> rates, LocalDate date) {
			return rates.stream()
				.filter(rate -> !rate.validFrom().isAfter(date))
				.max(Comparator.comparing(Rate::validFrom));
		}

	}

}
