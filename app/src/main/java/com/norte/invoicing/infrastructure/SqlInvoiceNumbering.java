package com.norte.invoicing.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.norte.invoicing.domain.InvoiceNumbering;
import com.norte.shared.application.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Component;

/**
 * Contador y cadena con SQL de PostgreSQL, dentro de la transacción de la emisión (ADR 0010). El tenant va explícito en
 * las sentencias además de en la RLS, porque las filas se crean aquí.
 */
@Component
class SqlInvoiceNumbering implements InvoiceNumbering {

	/**
	 * Crea el contador del ejercicio con el 1 o, si ya existe, lo incrementa. El {@code ON CONFLICT DO UPDATE} bloquea
	 * la fila hasta el final de la transacción: otra emisión de la misma serie espera y luego ve el número nuevo.
	 */
	private static final String NEXT = """
			insert into invoicing.invoice_counter (tenant_id, series_id, fiscal_year, last_number)
			values (:tenant, :series, :year, 1)
			on conflict (tenant_id, series_id, fiscal_year)
			do update set last_number = invoicing.invoice_counter.last_number + 1
			returning last_number""";

	private static final String ENSURE_CHAIN = """
			insert into invoicing.invoice_chain (tenant_id, last_hash) values (:tenant, null)
			on conflict (tenant_id) do nothing""";

	private static final String LOCK_CHAIN = "select last_hash from invoicing.invoice_chain where tenant_id = :tenant for update";

	private static final String ADVANCE = "update invoicing.invoice_chain set last_hash = :hash where tenant_id = :tenant";

	@PersistenceContext
	private EntityManager entityManager;

	@Override
	public int next(UUID seriesId, int fiscalYear) {
		Number number = (Number) entityManager.createNativeQuery(NEXT)
			.setParameter("tenant", TenantContext.requireTenantId())
			.setParameter("series", seriesId)
			.setParameter("year", fiscalYear)
			.getSingleResult();
		return number.intValue();
	}

	@Override
	public Optional<String> lockLastHash() {
		UUID tenant = TenantContext.requireTenantId();
		entityManager.createNativeQuery(ENSURE_CHAIN).setParameter("tenant", tenant).executeUpdate();
		@SuppressWarnings("unchecked")
		List<Object> rows = entityManager.createNativeQuery(LOCK_CHAIN).setParameter("tenant", tenant).getResultList();
		// La primera factura del tenant encadena con nada: la fila existe pero su huella es nula.
		return rows.isEmpty() || rows.getFirst() == null ? Optional.empty()
				: Optional.of(rows.getFirst().toString().strip());
	}

	@Override
	public void advance(String hash) {
		entityManager.createNativeQuery(ADVANCE)
			.setParameter("hash", hash)
			.setParameter("tenant", TenantContext.requireTenantId())
			.executeUpdate();
	}

}
