package com.norte.parties;

import java.util.Optional;
import java.util.UUID;

/**
 * API pública de {@code parties} para otros módulos (paso 1.16): los datos de una empresa que necesita una factura. El
 * resto del módulo es interno.
 */
public interface Customers {

	/** La empresa del tenant actual; vacío si no existe o es de otro tenant. */
	Optional<Customer> find(UUID companyId);

	/**
	 * Datos de facturación de una empresa.
	 * @param isCustomer si se le factura; una empresa solo proveedora no puede recibir facturas
	 * @param paymentMethodId su forma de pago, si tiene una propia
	 */
	record Customer(UUID id, String name, String taxId, boolean isCustomer, String addressLine1, String addressLine2,
			String postalCode, String city, String province, String country, String email,
			Optional<UUID> paymentMethodId) {
	}

}
