package com.norte.shared.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.norte.contract.model.DocumentLineDto;
import com.norte.contract.model.DocumentLineInputDto;
import com.norte.contract.model.DocumentRefDto;
import com.norte.contract.model.DocumentTaxKindDto;
import com.norte.contract.model.DocumentTaxLineDto;
import com.norte.contract.model.DocumentTotalsDto;
import com.norte.contract.model.FulfilmentStatusDto;
import com.norte.contract.model.MoneyDto;
import com.norte.contract.model.PostalAddressDto;
import com.norte.contract.model.ProductUnitDto;
import com.norte.shared.application.pricing.LinePricing.LineInput;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.error.ValidationException;
import com.norte.shared.domain.pricing.DocumentCalculator.TaxLine;
import com.norte.shared.domain.pricing.DocumentCalculator.Totals;
import com.norte.shared.domain.pricing.Fulfilment;
import com.norte.shared.domain.pricing.LineData;

/** Del contrato al dominio y al revés para lo común a todos los documentos (paso 3.1): líneas, desglose e importes. */
public final class Documents {

	private Documents() {
	}

	/** Importe en céntimos: «1210.00». */
	public static MoneyDto money(Money money) {
		return new MoneyDto(money.rounded().amount().setScale(2).toPlainString(), "EUR");
	}

	public static MoneyDto money(BigDecimal amount) {
		return money(Money.of(amount, Money.EUR));
	}

	/** Precio unitario, con hasta cuatro decimales. */
	public static MoneyDto price(Money money) {
		return new MoneyDto(money.toPlainString(), "EUR");
	}

	/** Los importes van en euros; otra moneda es un 422. */
	public static BigDecimal euros(String field, MoneyDto money) {
		if (money == null) {
			return null;
		}
		if (!"EUR".equals(money.getCurrency())) {
			throw ValidationException.of(field + ".currency", "currency.unsupported", "El importe va en euros.");
		}
		return new BigDecimal(money.getAmount());
	}

	/** Cantidad sin ceros de más: «2.5». */
	public static String quantity(BigDecimal quantity) {
		return quantity.signum() == 0 ? "0" : quantity.stripTrailingZeros().toPlainString();
	}

	/** Lo que no es un número queda en {@code null}, para que la validación lo señale en su campo. */
	public static BigDecimal quantity(String value) {
		try {
			return value == null ? null : new BigDecimal(value);
		}
		catch (NumberFormatException ex) {
			return null;
		}
	}

	public static List<LineInput> lineInputs(List<DocumentLineInputDto> lines) {
		return lines == null ? List.of()
				: lines.stream()
					.map(line -> new LineInput(line.getProductId(), line.getDescription(), quantity(line.getQuantity()),
							line.getUnit() == null ? null : line.getUnit().getValue(),
							euros("unitPrice", line.getUnitPrice()),
							line.getDiscount() == null ? null : new BigDecimal(line.getDiscount()),
							line.getTaxTypeId()))
					.toList();
	}

	public static DocumentLineDto line(LineData line) {
		var dto = new DocumentLineDto(line.description(), quantity(line.quantity()),
				ProductUnitDto.fromValue(line.unit()), price(line.unitPrice()), line.taxTypeId(),
				line.vatRate().toPlainString(), line.surchargeRate().toPlainString(), money(line.base()));
		dto.setProductId(line.productId());
		dto.setDiscount(line.discount().isZero() ? null : line.discount().toPlainString());
		return dto;
	}

	public static DocumentTaxLineDto tax(TaxLine tax) {
		return new DocumentTaxLineDto(DocumentTaxKindDto.fromValue(tax.kind().code()), tax.rate().toPlainString(),
				money(tax.base()), money(tax.amount()));
	}

	public static DocumentTotalsDto totals(Totals totals) {
		return new DocumentTotalsDto(money(totals.base()), money(totals.vat()), money(totals.surcharge()),
				money(totals.withholding()), money(totals.total()));
	}

	/** Otro documento por su número; un borrador de factura aún no tiene. */
	public static DocumentRefDto ref(UUID id, String number) {
		var dto = new DocumentRefDto(id);
		dto.setNumber(number);
		return dto;
	}

	public static FulfilmentStatusDto fulfilment(Fulfilment status) {
		return FulfilmentStatusDto.fromValue(status.code());
	}

	public static PostalAddressDto address(String line1, String line2, String postalCode, String city, String province,
			String country) {
		var dto = new PostalAddressDto(country == null ? "ES" : country);
		dto.setLine1(line1);
		dto.setLine2(line2);
		dto.setPostalCode(postalCode);
		dto.setCity(city);
		dto.setProvince(province);
		return dto;
	}

}
