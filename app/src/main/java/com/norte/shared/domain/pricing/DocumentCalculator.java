package com.norte.shared.domain.pricing;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;

/**
 * Totales de un documento (presupuesto, pedido, factura…) con el redondeo del ADR 0010: la base de cada línea se redondea a céntimos una vez; las bases
 * se agrupan por porcentaje de IVA (y de recargo) y la cuota de cada grupo se calcula una sola vez sobre su suma; la
 * retención, sobre la suma de todas las bases. El total ya no se redondea más.
 */
public final class DocumentCalculator {

	private DocumentCalculator() {
	}

	/**
	 * @param lines líneas con los porcentajes vigentes en la fecha del documento
	 * @param equivalenceSurcharge si el cliente está en el recargo de equivalencia
	 * @param withholding porcentaje de retención de IRPF, si el documento la lleva
	 */
	public static Totals calculate(List<Line> lines, boolean equivalenceSurcharge, Optional<Percentage> withholding) {
		Objects.requireNonNull(lines, "lines");
		Money zero = Money.zero(Money.EUR);
		List<Money> bases = lines.stream().map(Line::base).toList();

		// Grupos en el orden en que aparecen sus tipos, para que el desglose siga el de las líneas.
		var groups = new LinkedHashMap<Group, Money>();
		for (int i = 0; i < lines.size(); i++) {
			Line line = lines.get(i);
			var group = new Group(line.vatRate(), equivalenceSurcharge ? line.surchargeRate() : Percentage.ZERO);
			groups.merge(group, bases.get(i), Money::plus);
		}

		var taxes = new ArrayList<TaxLine>();
		Money base = zero;
		Money vat = zero;
		Money surcharge = zero;
		for (Map.Entry<Group, Money> entry : groups.entrySet()) {
			Group group = entry.getKey();
			Money groupBase = entry.getValue();
			Money groupVat = groupBase.percentRounded(group.vat());
			taxes.add(new TaxLine(TaxLine.Kind.VAT, group.vat(), groupBase, groupVat));
			base = base.plus(groupBase);
			vat = vat.plus(groupVat);
		}
		if (equivalenceSurcharge) {
			for (Map.Entry<Group, Money> entry : groups.entrySet()) {
				Group group = entry.getKey();
				if (!group.surcharge().isZero()) {
					Money amount = entry.getValue().percentRounded(group.surcharge());
					taxes.add(new TaxLine(TaxLine.Kind.SURCHARGE, group.surcharge(), entry.getValue(), amount));
					surcharge = surcharge.plus(amount);
				}
			}
		}
		Money withheld = zero;
		if (withholding.isPresent()) {
			withheld = base.percentRounded(withholding.get());
			taxes.add(new TaxLine(TaxLine.Kind.WITHHOLDING, withholding.get(), base, withheld));
		}
		Money total = base.plus(vat).plus(surcharge).minus(withheld);
		return new Totals(bases, List.copyOf(taxes), base, vat, surcharge, withheld, total);
	}

	/**
	 * Una línea: cantidad (puede ser negativa en una rectificativa), precio unitario sin impuestos, descuento y los
	 * porcentajes que se le aplican.
	 */
	public record Line(BigDecimal quantity, Money unitPrice, Percentage discount, Percentage vatRate,
			Percentage surchargeRate) {

		public Line {
			Objects.requireNonNull(quantity, "quantity");
			Objects.requireNonNull(unitPrice, "unitPrice");
			Objects.requireNonNull(discount, "discount");
			Objects.requireNonNull(vatRate, "vatRate");
			Objects.requireNonNull(surchargeRate, "surchargeRate");
		}

		/** {@code cantidad × precio × (1 − descuento)}, redondeada a céntimos una sola vez. */
		public Money base() {
			BigDecimal factor = quantity.multiply(BigDecimal.ONE.subtract(discount.fraction()));
			return unitPrice.timesRounded(factor);
		}

	}

	private record Group(Percentage vat, Percentage surcharge) {
	}

	/** Una fila del desglose: IVA, recargo o retención, con su porcentaje, la base sobre la que se aplica y la cuota. */
	public record TaxLine(Kind kind, Percentage rate, Money base, Money amount) {

		public enum Kind {

			VAT("vat"), SURCHARGE("surcharge"), WITHHOLDING("withholding");

			private final String code;

			Kind(String code) {
				this.code = code;
			}

			public String code() {
				return code;
			}

			public static Kind fromCode(String code) {
				for (Kind kind : values()) {
					if (kind.code.equals(code)) {
						return kind;
					}
				}
				throw new IllegalArgumentException("Unknown tax line kind: " + code);
			}

		}

	}

	/**
	 * Resultado: base de cada línea (en el mismo orden), desglose y totales en céntimos. {@code total} es
	 * {@code base + vat + surcharge − withholding}.
	 */
	public record Totals(List<Money> lineBases, List<TaxLine> taxes, Money base, Money vat, Money surcharge,
			Money withholding, Money total) {
	}

}
