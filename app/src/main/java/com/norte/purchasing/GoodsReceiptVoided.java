package com.norte.purchasing;

import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/** Se ha anulado una recepción: su mercancía sale del almacén (paso 4.1). */
public record GoodsReceiptVoided(UUID tenantId, UUID goodsReceiptId, String number) implements TenantScoped {
}
