package com.norte.treasury.domain;

import java.util.Locale;

/** Sentido de un vencimiento: a cobrar de un cliente o a pagar a un proveedor. */
public enum Direction {

	RECEIVABLE, PAYABLE;

	public String code() {
		return name().toLowerCase(Locale.ROOT);
	}

	public static Direction fromCode(String code) {
		return valueOf(code.toUpperCase(Locale.ROOT));
	}

}
