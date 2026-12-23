package com.norte.shared.application.search;

import java.util.List;
import java.util.UUID;

import com.norte.shared.domain.access.TenantAccess;

/**
 * Lo que un módulo aporta a la búsqueda global de la paleta de comandos (paso 2.8). Cada módulo implementa el suyo
 * como bean, así {@code shared} no depende de los módulos: es al revés.
 */
public interface SearchProvider {

	/** Orden en los resultados: empresas, contactos, oportunidades, presupuestos, pedidos, facturas. */
	int order();

	/** Si el usuario puede ver estos resultados: el módulo contratado y el permiso de lectura. */
	boolean available(TenantAccess access);

	/** Hasta {@code limit} resultados del texto, ya en el tenant actual (RLS). */
	List<Hit> search(String query, int limit);

	/**
	 * @param kind {@code company}, {@code contact}, {@code opportunity}, {@code quote},
	 * {@code sales_order} o {@code invoice}
	 * @param detail dato secundario ya legible, o {@code null}
	 * @param companyId empresa de un contacto, o {@code null}
	 */
	record Hit(String kind, UUID id, String title, String detail, UUID companyId) {
	}

	/** Texto para un LIKE: en minúsculas, entre comodines y con los comodines del usuario escapados. */
	static String like(String query) {
		return "%" + query.strip()
			.toLowerCase(java.util.Locale.ROOT)
			.replace("\\", "\\\\")
			.replace("%", "\\%")
			.replace("_", "\\_") + "%";
	}

}
