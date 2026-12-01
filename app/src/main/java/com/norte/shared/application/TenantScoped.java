package com.norte.shared.application;

import java.util.UUID;

/**
 * Evento o trabajo que pertenece a un tenant (paso 2.1). Los oyentes de eventos que lo reciben se ejecutan con ese
 * tenant como actual aunque no haya petición HTTP (oyentes asíncronos, reintentos del registro de publicaciones al
 * arrancar), así que sus transacciones ven solo las filas del tenant por RLS.
 */
public interface TenantScoped {

	UUID tenantId();

}
