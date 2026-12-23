package com.norte.shared.application.documents;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.norte.shared.application.validation.Violations;

/** Cuánto se entrega o se recibe de una línea de pedido (pasos 3.5 y 4.2). */
public record LineQuantity(UUID orderLineId, BigDecimal quantity) {

	/** Cantidad por línea, comprobando que cada una existe, no se repite y no pasa de lo pendiente. */
	public static Map<UUID, BigDecimal> validate(Violations check, List<LineQuantity> lines,
			Map<UUID, BigDecimal> pending) {
		var result = new LinkedHashMap<UUID, BigDecimal>();
		if (lines == null || lines.isEmpty()) {
			check.add("lines", "invoice.lines.empty", "Hace falta al menos una línea.");
			return result;
		}
		for (int i = 0; i < lines.size(); i++) {
			LineQuantity line = lines.get(i);
			BigDecimal left = pending.get(line.orderLineId());
			if (left == null || result.containsKey(line.orderLineId())) {
				check.add("lines[" + i + "].orderLineId", "order_line.unknown",
						"La línea no es del pedido o está repetida.");
				continue;
			}
			if (line.quantity() == null || line.quantity().signum() <= 0
					|| line.quantity().stripTrailingZeros().scale() > 4) {
				check.add("lines[" + i + "].quantity", "quantity.negative", "La cantidad tiene que ser mayor que cero.");
			}
			else if (line.quantity().compareTo(left) > 0) {
				check.add("lines[" + i + "].quantity", "order_line.exceeds", "No puede pasar de lo que queda pendiente.");
			}
			result.put(line.orderLineId(), line.quantity());
		}
		return result;
	}

}
