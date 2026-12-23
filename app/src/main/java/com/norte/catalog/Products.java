package com.norte.catalog;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * API pública de {@code catalog} para otros módulos (paso 3.4): lo que ventas, compras, inventario y contabilidad
 * necesitan saber de un producto.
 */
public interface Products {

	/** Los productos que existen, por id; los demás no aparecen. */
	Map<UUID, Item> find(Collection<UUID> ids);

	/** Productos físicos sin archivar cuyo nombre o referencia contiene el texto, por nombre. Sin texto, todos. */
	List<Item> searchStocked(String query, int limit);

	/** @param stocked si es un producto físico, que se entrega y se almacena; un servicio, no */
	record Item(UUID id, String reference, String name, String unit, boolean stocked) {
	}

}
