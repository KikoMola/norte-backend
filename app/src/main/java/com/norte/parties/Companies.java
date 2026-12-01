package com.norte.parties;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * API pública de {@code parties} para los módulos que se cuelgan de una empresa (paso 2.5: oportunidades y
 * actividades): comprobar que existe, sus nombres para listados y buscar por nombre.
 */
public interface Companies {

	boolean exists(UUID companyId);

	/** Si el contacto existe y es de esa empresa. */
	boolean hasContact(UUID companyId, UUID contactId);

	/** Nombre de cada empresa; las que no existen no aparecen. */
	Map<UUID, String> names(Collection<UUID> companyIds);

	/** Nombre completo de cada contacto; los que no existen no aparecen. */
	Map<UUID, String> contactNames(Collection<UUID> contactIds);

	/** Empresas cuyo nombre o nombre comercial contiene el texto, hasta {@code limit}. */
	List<UUID> idsMatching(String query, int limit);

}
