package com.norte.invoicing;

import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/** Se ha borrado un borrador (paso 3.6). Quien lo creó, un pedido, vuelve a tener pendiente lo que facturaba. */
public record InvoiceDraftDeleted(UUID tenantId, UUID invoiceId) implements TenantScoped {
}
