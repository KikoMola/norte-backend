package com.norte.crm;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/**
 * Se ha perdido una oportunidad (paso 2.5), con su motivo ({@code price}, {@code competitor}…).
 * @param amount en euros, sin impuestos
 */
public record OpportunityLost(UUID tenantId, UUID opportunityId, UUID companyId, String ownerId, BigDecimal amount,
		String reason, Instant lostAt) implements TenantScoped {
}
