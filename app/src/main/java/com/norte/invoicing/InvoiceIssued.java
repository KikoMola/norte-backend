package com.norte.invoicing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.norte.shared.application.TenantScoped;

/**
 * Se ha emitido una factura (paso 1.16). Se publica aunque de momento no lo escuche nadie: la tesorería (hito 4), la
 * contabilidad (hito 5) y Verifactu (hito 6) se colgarán de aquí. Spring Modulith lo guarda en su registro de
 * publicaciones, así no se pierde si un oyente falla.
 * @param total en euros, con céntimos
 */
public record InvoiceIssued(UUID tenantId, UUID invoiceId, String number, LocalDate issueDate, UUID customerId,
		BigDecimal total) implements TenantScoped {
}
