package com.norte.shared.domain.access;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Catálogo de permisos por acción (paso 1.3), con forma {@code resource:action}. El código del permiso viaja en
 * {@code GET /me} y lo usa la directiva {@code *appCan} del frontend, así que es estable: no se renombra.
 *
 * <p>Un permiso de un módulo contratable solo se concede si el tenant tiene ese módulo activo.
 */
public enum Permission {

	COMPANY_READ("company:read", null),
	COMPANY_EDIT("company:edit", null),

	PRODUCT_READ("product:read", null),
	PRODUCT_EDIT("product:edit", null),

	SETTINGS_READ("settings:read", null),
	SETTINGS_EDIT("settings:edit", null),
	/** Ver a los compañeros para asignarles trabajo (paso 2.5). */
	USER_READ("user:read", null),

	QUOTE_READ("quote:read", BusinessModule.SALES),
	/** Crear, cambiar, enviar y cerrar presupuestos. */
	QUOTE_EDIT("quote:edit", BusinessModule.SALES),
	/** Pedidos de venta y albaranes. */
	SALES_ORDER_READ("sales-order:read", BusinessModule.SALES),
	/** Crear, cambiar, cancelar y entregar pedidos. */
	SALES_ORDER_EDIT("sales-order:edit", BusinessModule.SALES),

	INVOICE_READ("invoice:read", BusinessModule.INVOICING),
	/** Crear y modificar borradores. */
	INVOICE_EDIT("invoice:edit", BusinessModule.INVOICING),
	/** Emitir: asigna número y la factura pasa a ser inmutable. */
	INVOICE_ISSUE("invoice:issue", BusinessModule.INVOICING),
	INVOICE_SEND("invoice:send", BusinessModule.INVOICING),
	/** Registrar cobros. */
	INVOICE_COLLECT("invoice:collect", BusinessModule.INVOICING),

	PURCHASE_ORDER_READ("purchase-order:read", BusinessModule.PURCHASING),
	/** Crear, cambiar, enviar y recibir pedidos de compra. */
	PURCHASE_ORDER_EDIT("purchase-order:edit", BusinessModule.PURCHASING),
	SUPPLIER_INVOICE_READ("supplier-invoice:read", BusinessModule.PURCHASING),
	/** Crear, registrar y anular facturas de proveedor. */
	SUPPLIER_INVOICE_EDIT("supplier-invoice:edit", BusinessModule.PURCHASING),
	/** Registrar pagos. */
	SUPPLIER_INVOICE_PAY("supplier-invoice:pay", BusinessModule.PURCHASING),

	/** Vencimientos, bancos, mandatos y remesas. */
	TREASURY_READ("treasury:read", BusinessModule.TREASURY),
	/** Cobrar y pagar vencimientos, remesar, importar extractos y conciliar. */
	TREASURY_EDIT("treasury:edit", BusinessModule.TREASURY),

	/** Plan contable, asientos y libros. */
	ACCOUNTING_READ("accounting:read", BusinessModule.ACCOUNTING),
	/** Cuentas y asientos manuales. */
	ACCOUNTING_EDIT("accounting:edit", BusinessModule.ACCOUNTING),
	/** Cerrar y reabrir periodos, y cerrar ejercicios. */
	ACCOUNTING_CLOSE("accounting:close", BusinessModule.ACCOUNTING),

	/** Existencias, almacenes y movimientos. */
	INVENTORY_READ("inventory:read", BusinessModule.INVENTORY),
	/** Almacenes, recuentos y traspasos. */
	INVENTORY_EDIT("inventory:edit", BusinessModule.INVENTORY),

	OPPORTUNITY_READ("opportunity:read", BusinessModule.CRM),
	/** Crear, editar, mover por el embudo, ganar, perder y reabrir. */
	OPPORTUNITY_EDIT("opportunity:edit", BusinessModule.CRM),
	ACTIVITY_READ("activity:read", BusinessModule.CRM),
	/** Registrar, cambiar, marcar como hechas y borrar actividades. */
	ACTIVITY_EDIT("activity:edit", BusinessModule.CRM);

	private final String code;

	private final BusinessModule module;

	Permission(String code, BusinessModule module) {
		this.code = code;
		this.module = module;
	}

	public String code() {
		return code;
	}

	/** Módulo al que pertenece; vacío si es común. */
	public Optional<BusinessModule> module() {
		return Optional.ofNullable(module);
	}

	public static Optional<Permission> fromCode(String code) {
		return Arrays.stream(values()).filter(permission -> permission.code.equals(code)).findFirst();
	}

	/**
	 * Permisos con los que nace cada rol del realm en un tenant nuevo. Después, cada tenant puede cambiarlos.
	 *
	 * <ul>
	 * <li>{@code admin}: todo.
	 * <li>{@code user}: todo salvo cambiar los ajustes de la empresa.
	 * </ul>
	 */
	public static Set<Permission> defaultsFor(String role) {
		return switch (role) {
			case Roles.ADMIN -> Set.of(values());
			case Roles.USER -> Arrays.stream(values())
				.filter(permission -> permission != SETTINGS_EDIT)
				.collect(Collectors.toUnmodifiableSet());
			default -> Set.of();
		};
	}

	/** Roles del realm con permisos por defecto. */
	public static List<String> defaultRoles() {
		return List.of(Roles.ADMIN, Roles.USER);
	}

	/** Roles del realm de Keycloak ({@code infra/keycloak/realm-norte.json}). */
	public static final class Roles {

		public static final String ADMIN = "admin";

		public static final String USER = "user";

		private Roles() {
		}

	}

}
