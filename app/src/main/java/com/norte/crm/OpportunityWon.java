package com.norte.crm;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/**
 * Se ha ganado una oportunidad (paso 2.5). Se publica aunque de momento no lo escuche nadie: ventas (hito 3) podrá
 * ofrecer convertirla en presupuesto o pedido.
 * @param amount en euros, sin impuestos
 */
public record OpportunityWon(UUID tenantId, UUID opportunityId, UUID companyId, String ownerId, BigDecimal amount,
		Instant wonAt) implements TenantScoped {
}
