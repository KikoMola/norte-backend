package com.norte.shared.application.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.norte.shared.application.tax.TaxTypeService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.error.ValidationException;
import com.norte.shared.domain.pricing.DocumentCalculator;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import com.norte.shared.domain.pricing.LineData;
import com.norte.shared.domain.tax.TaxRatePeriod.Rate;
import com.norte.shared.domain.tax.TaxType;

import org.springframework.stereotype.Service;

/**
 * Líneas de cualquier documento (paso 3.1, ADR 0011): las valida y les pone los porcentajes vigentes en su fecha, su
 * base y los totales.
 */
@Service
public class LinePricing {

	/** Unidades de las líneas: las mismas que las del catálogo (paso 1.11). */
	public static final Set<String> UNITS = Set.of("unit", "hour", "day", "month", "kg", "km", "m", "m2", "l");

	public static final int MAX_LINES = 200;

	private final TaxTypeService taxTypes;

	LinePricing(TaxTypeService taxTypes) {
		this.taxTypes = taxTypes;
	}

	/**
	 * Valida las líneas y anota lo que falle en {@code lines[i].campo}. Devuelve las correctas, aún sin porcentajes ni
	 * bases: eso lo pone {@link #price}.
	 * @param date fecha del documento; {@code null} si no es válida (ya se habrá anotado)
	 */
	public List<LineData> validate(Violations check, List<LineInput> input, LocalDate date) {
		List<LineInput> lines = input == null ? List.of() : input;
		if (lines.size() > MAX_LINES) {
			check.add("lines", "invoice.lines.size", "Un documento admite hasta " + MAX_LINES + " líneas.");
		}
		var valid = new ArrayList<LineData>();
		for (int i = 0; i < lines.size(); i++) {
			validLine(check, "lines[" + i + "].", lines.get(i), date).ifPresent(valid::add);
		}
		return valid;
	}

	/** Para presupuestos y pedidos: hace falta alguna línea y sus cantidades no pueden ser negativas. */
	public List<LineData> validateOrder(Violations check, List<LineInput> input, LocalDate date) {
		if (input == null || input.isEmpty()) {
			check.add("lines", "invoice.lines.empty", "Hace falta al menos una línea.");
			return List.of();
		}
		for (int i = 0; i < input.size(); i++) {
			if (input.get(i).quantity() != null && input.get(i).quantity().signum() < 0) {
				check.add("lines[" + i + "].quantity", "quantity.negative", "La cantidad tiene que ser mayor que cero.");
			}
		}
		return validate(check, input, date);
	}

	private Optional<LineData> validLine(Violations check, String prefix, LineInput line, LocalDate date) {
		String description = check.required(prefix + "description", line.description(), 1000);
		BigDecimal quantity = line.quantity();
		if (quantity == null || quantity.signum() == 0 || quantity.stripTrailingZeros().scale() > 4) {
			check.add(prefix + "quantity", "invoice.line.quantity.invalid",
					"La cantidad no puede ser cero y admite hasta 4 decimales.");
			quantity = null;
		}
		if (line.unit() == null || !UNITS.contains(line.unit())) {
			check.add(prefix + "unit", "product.unit.invalid", "La unidad no es una de las admitidas.");
		}
		BigDecimal price = line.unitPrice();
		if (price == null || price.signum() < 0 || price.stripTrailingZeros().scale() > 4) {
			check.add(prefix + "unitPrice", "amount.invalid", "El importe no es válido.");
			price = null;
		}
		Percentage discount = Percentage.ZERO;
		if (line.discount() != null) {
			try {
				discount = new Percentage(line.discount());
			}
			catch (IllegalArgumentException ex) {
				check.add(prefix + "discount", "rate.invalid", "Tiene que ser un porcentaje entre 0 y 100.");
			}
		}
		Optional<Rate> rate = Optional.empty();
		if (line.taxTypeId() == null || !taxTypes.exists(line.taxTypeId(), TaxType.Kind.VAT)) {
			check.add(prefix + "taxTypeId", "product.tax_type.invalid", "Tiene que ser un tipo de IVA de este tenant.");
		}
		else if (date != null) {
			rate = taxTypes.rateOn(line.taxTypeId(), date);
			if (rate.isEmpty()) {
				check.add(prefix + "taxTypeId", "invoice.tax_rate.missing",
						"Ese tipo no tiene porcentaje vigente en la fecha del documento.");
			}
		}
		if (description == null || quantity == null || price == null || rate.isEmpty()) {
			return Optional.empty();
		}
		Money unitPrice = Money.of(price, Money.EUR);
		return Optional.of(new LineData(line.productId(), description, quantity, line.unit(), unitPrice, discount,
				line.taxTypeId(), Percentage.ZERO, Percentage.ZERO, Money.zero(Money.EUR)));
	}

	/** Pone a cada línea los porcentajes vigentes en {@code date} y calcula bases y totales (ADR 0010). */
	public Priced price(List<LineData> lines, LocalDate date, boolean equivalenceSurcharge, UUID withholdingTypeId) {
		var withRates = new ArrayList<LineData>();
		for (LineData line : lines) {
			Rate rate = taxTypes.rateOn(line.taxTypeId(), date)
				.orElseThrow(() -> ValidationException.of("lines", "invoice.tax_rate.missing",
						"Algún tipo de IVA no tiene porcentaje vigente en la fecha del documento."));
			withRates.add(new LineData(line.productId(), line.description(), line.quantity(), line.unit(),
					line.unitPrice(), line.discount(), line.taxTypeId(), rate.rate(),
					rate.equivalenceSurcharge().orElse(Percentage.ZERO), Money.zero(Money.EUR)));
		}
		Totals totals = DocumentCalculator.calculate(calculatorLines(withRates), equivalenceSurcharge,
				withholdingRate(withholdingTypeId, date));
		var priced = new ArrayList<LineData>();
		for (int i = 0; i < withRates.size(); i++) {
			LineData line = withRates.get(i);
			priced.add(new LineData(line.productId(), line.description(), line.quantity(), line.unit(),
					line.unitPrice(), line.discount(), line.taxTypeId(), line.vatRate(), line.surchargeRate(),
					totals.lineBases().get(i)));
		}
		return new Priced(List.copyOf(priced), totals);
	}

	/** Totales de unas líneas que ya llevan sus porcentajes. */
	public Totals totals(List<LineData> lines, LocalDate date, boolean equivalenceSurcharge, UUID withholdingTypeId) {
		return DocumentCalculator.calculate(calculatorLines(lines), equivalenceSurcharge,
				withholdingRate(withholdingTypeId, date));
	}

	/** Igual, con el porcentaje de retención que se guardó con el documento. */
	public static Totals totals(List<LineData> lines, boolean equivalenceSurcharge, Optional<Percentage> withholding) {
		return DocumentCalculator.calculate(calculatorLines(lines), equivalenceSurcharge, withholding);
	}

	private static List<DocumentCalculator.Line> calculatorLines(List<LineData> lines) {
		return lines.stream()
			.map(line -> new DocumentCalculator.Line(line.quantity(), line.unitPrice(), line.discount(), line.vatRate(),
					line.surchargeRate()))
			.toList();
	}

	private Optional<Percentage> withholdingRate(UUID withholdingTypeId, LocalDate date) {
		return withholdingTypeId == null ? Optional.empty()
				: taxTypes.rateOn(withholdingTypeId, date).map(Rate::rate);
	}

	/** Una línea tal como llega. {@code discount} es un porcentaje (0 a 100). */
	public record LineInput(UUID productId, String description, BigDecimal quantity, String unit, BigDecimal unitPrice,
			BigDecimal discount, UUID taxTypeId) {
	}

	/** Líneas con sus porcentajes y bases, y los totales del documento. */
	public record Priced(List<LineData> lines, Totals totals) {
	}

}
