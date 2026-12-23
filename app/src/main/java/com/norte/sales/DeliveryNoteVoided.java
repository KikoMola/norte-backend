package com.norte.sales;

import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/** Se ha anulado un albarán: su mercancía vuelve al almacén (paso 3.5). */
public record DeliveryNoteVoided(UUID tenantId, UUID deliveryNoteId, String number) implements TenantScoped {
}
