package com.norte.invoicing.domain;

import java.util.Optional;
import java.util.UUID;

/**
 * Numeración y encadenamiento de las facturas al emitir (pasos 1.13 y 1.14, ADR 0010). Las dos operaciones bloquean
 * su fila hasta el final de la transacción: si la emisión falla, el número y el eslabón vuelven a quedar libres.
 */
public interface InvoiceNumbering {

	/** Siguiente número de la serie en el ejercicio (el primero es 1), sin huecos ni repetidos. */
	int next(UUID seriesId, int fiscalYear);

	/** Huella de la última factura emitida del tenant, bloqueada hasta que se llame a {@link #advance}. */
	Optional<String> lockLastHash();

	/** Deja {@code hash} como último eslabón de la cadena. */
	void advance(String hash);

}
