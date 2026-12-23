package com.norte.shared.application.documents;

import java.time.LocalDate;

/**
 * Número de los documentos internos (paso 3.1, ADR 0011): {@code P2026-00001}. Uno por prefijo y ejercicio. Las facturas
 * emitidas no lo usan: tienen su serie, sin huecos.
 */
public interface DocumentNumbering {

	/** El siguiente número del ejercicio de {@code date}. El contador queda bloqueado hasta el final de la transacción. */
	String next(Prefix prefix, LocalDate date);

	enum Prefix {

		/** Presupuesto. */
		P,
		/** Pedido de venta. */
		PV,
		/** Albarán. */
		A,
		/** Pedido de compra. */
		PC,
		/** Recepción. */
		RC,
		/** Factura de proveedor, con nuestro número de registro. */
		FP,
		/** Remesa de recibos. */
		RM,
		/** Asiento contable. */
		AS

	}

}
