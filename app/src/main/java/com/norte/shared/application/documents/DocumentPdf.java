package com.norte.shared.application.documents;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import com.norte.shared.domain.pricing.DocumentCalculator.TaxLine;
import com.norte.shared.domain.pricing.LineData;
import com.norte.shared.domain.settings.CompanySettings;

/**
 * PDF de un documento: factura (paso 1.16), presupuesto (3.3), albarán (3.5) o pedido de compra (4.1). Lo implementa la
 * infraestructura; aquí solo se dice qué lleva.
 */
public interface DocumentPdf {

	/** Nombre corto de cada unidad en los documentos. */
	Map<String, String> UNIT_LABELS = Map.of("unit", "ud.", "hour", "h", "day", "día", "month", "mes", "kg", "kg", "km",
			"km", "m", "m", "m2", "m²", "l", "l");

	byte[] render(Document document);

	/** {@code 30/11/2026}. */
	static String date(LocalDate date) {
		return DateTimeFormatter.ofPattern("dd/MM/yyyy").format(date);
	}

	/**
	 * Todo lo que se pinta, ya decidido: el PDF no consulta nada.
	 * @param title «FACTURA», «PRESUPUESTO»…
	 * @param facts renglones bajo el número: «Fecha: 30/11/2026»
	 * @param issuer el tenant
	 * @param partyLabel «CLIENTE» o «PROVEEDOR»
	 * @param priced si lleva precios y totales; un albarán no
	 * @param footnote pie de cada página, como la huella de una factura
	 */
	record Document(String title, String number, List<String> facts, Party issuer, String partyLabel, Party party,
			List<LineData> lines, boolean priced, List<TaxLine> taxes, Money base, Money total,
			Optional<String> paymentMethod, List<Due> dues, Optional<String> notes, Optional<String> footnote) {
	}

	/** Emisor o destinatario tal como aparecen en el documento. */
	record Party(String name, String taxId, List<String> addressLines, Optional<String> email) {

		/** El tenant, con los datos de sus ajustes. */
		public static Party of(CompanySettings.Details company) {
			return of(company.legalName(), company.taxId(), company.addressLine1(), company.addressLine2(),
					company.postalCode(), company.city(), company.province(), company.email());
		}

		public static Party of(String name, String taxId, String line1, String line2, String postalCode, String city,
				String province, String email) {
			var lines = new ArrayList<String>();
			Optional.ofNullable(line1).ifPresent(lines::add);
			Optional.ofNullable(line2).ifPresent(lines::add);
			String place = join(" ", postalCode, city);
			String region = join(", ", place.isBlank() ? null : place, province);
			if (!region.isBlank()) {
				lines.add(region);
			}
			return new Party(name, taxId, List.copyOf(lines), Optional.ofNullable(email));
		}

		private static String join(String separator, String... parts) {
			return Stream.of(parts).filter(Objects::nonNull).collect(Collectors.joining(separator));
		}

	}

}
