package com.norte.purchasing;

import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/** Se ha registrado o quitado un pago de una factura de proveedor (paso 4.2). */
public record SupplierPaymentsChanged(UUID tenantId, UUID supplierInvoiceId) implements TenantScoped {
}
