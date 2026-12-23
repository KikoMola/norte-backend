package com.norte.treasury.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Identificador del acreedor SEPA: país, dos dígitos de control, sufijo del banco (tres) y el NIF. El control es el
 * módulo 97 del IBAN, sin contar el sufijo.
 */
public record CreditorId(String value) {

	private static final Pattern SHAPE = Pattern.compile("^[A-Z]{2}[0-9]{2}[A-Z0-9]{3}[A-Z0-9]{1,28}$");

	public CreditorId {
		if (value == null || !SHAPE.matcher(value).matches() || mod97(value) != 1) {
			throw new IllegalArgumentException("Invalid SEPA creditor identifier");
		}
	}

	public static CreditorId of(String raw) {
		return new CreditorId(raw.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT));
	}

	private static int mod97(String value) {
		String rearranged = value.substring(7) + value.substring(0, 4);
		int rest = 0;
		for (char c : rearranged.toCharArray()) {
			int digit = Character.getNumericValue(c);
			rest = (rest * (digit > 9 ? 100 : 10) + digit) % 97;
		}
		return rest;
	}

}
