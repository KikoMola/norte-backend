package com.norte.shared.domain.pricing;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

/** Cuánto se ha hecho de lo pedido: entregado, recibido o facturado (paso 3.4). */
public enum Fulfilment {

	PENDING, PARTIAL, DONE,
	/** No hay nada que entregar: solo servicios. */
	NOT_NEEDED;

	public String code() {
		return name().toLowerCase(Locale.ROOT);
	}

	public static Fulfilment fromCode(String code) {
		return valueOf(code.toUpperCase(Locale.ROOT));
	}

	/** Lo hecho de cada línea frente a lo pedido. */
	public static Fulfilment of(List<Progress> lines) {
		if (lines.isEmpty()) {
			return NOT_NEEDED;
		}
		if (lines.stream().allMatch(line -> line.done().compareTo(line.wanted()) >= 0)) {
			return DONE;
		}
		return lines.stream().allMatch(line -> line.done().signum() == 0) ? PENDING : PARTIAL;
	}

	public record Progress(BigDecimal wanted, BigDecimal done) {
	}

}
