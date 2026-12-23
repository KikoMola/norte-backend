package com.norte.purchasing;

import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/** Se ha anulado una factura de proveedor registrada (paso 4.2). */
public record SupplierInvoiceVoided(UUID tenantId, UUID supplierInvoiceId, String number) implements TenantScoped {
}
