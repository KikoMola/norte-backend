package com.norte.purchasing;

import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/** Se ha registrado una factura de proveedor (paso 4.2): hay una deuda nueva. */
public record SupplierInvoiceRegistered(UUID tenantId, UUID supplierInvoiceId, String number) implements TenantScoped {
}
