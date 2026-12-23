package com.norte.invoicing;

import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/** Se ha registrado o quitado un cobro de una factura (paso 4.3). Quien escucha pide su estado actual. */
public record InvoicePaymentsChanged(UUID tenantId, UUID invoiceId) implements TenantScoped {
}
