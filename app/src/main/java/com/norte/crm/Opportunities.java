package com.norte.crm;

import java.util.UUID;

/** API pública de {@code crm} para otros módulos (paso 3.3): un presupuesto puede salir de una oportunidad. */
public interface Opportunities {

	boolean exists(UUID opportunityId);

}
