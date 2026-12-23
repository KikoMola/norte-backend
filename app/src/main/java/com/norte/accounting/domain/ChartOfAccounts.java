package com.norte.accounting.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Plan contable inicial (paso 5.1): las cuentas del PGC de pymes (Real Decreto 1515/2007) que usa una empresa pequeña.
 * Cada tenant añade las suyas.
 */
public final class ChartOfAccounts {

	public static final String PROFIT = "129";

	public static final String SUPPLIERS = "400";

	public static final String CUSTOMERS = "430";

	public static final String INPUT_VAT = "472";

	public static final String WITHHELD_TO_US = "473";

	public static final String WITHHELD_BY_US = "4751";

	public static final String OUTPUT_VAT = "477";

	public static final String CASH = "570";

	public static final String BANKS = "572";

	public static final String PURCHASES = "600";

	public static final String OTHER_SERVICES = "629";

	public static final String SALES = "700";

	public static final String SERVICES = "705";

	/** Las que usan los asientos automáticos. */
	public static final Set<String> AUTOMATIC = Set.of(PROFIT, SUPPLIERS, CUSTOMERS, INPUT_VAT, WITHHELD_TO_US,
			WITHHELD_BY_US, OUTPUT_VAT, CASH, BANKS, PURCHASES, OTHER_SERVICES, SALES, SERVICES);

	/** Código y nombre de cada cuenta inicial, en orden. */
	public static final Map<String, String> INITIAL = parse("""
			100 Capital social
			112 Reserva legal
			113 Reservas voluntarias
			118 Aportaciones de socios o propietarios
			120 Remanente
			121 Resultados negativos de ejercicios anteriores
			129 Resultado del ejercicio
			170 Deudas a largo plazo con entidades de crédito
			173 Proveedores de inmovilizado a largo plazo
			206 Aplicaciones informáticas
			210 Terrenos y bienes naturales
			211 Construcciones
			213 Maquinaria
			214 Utillaje
			216 Mobiliario
			217 Equipos para procesos de información
			218 Elementos de transporte
			280 Amortización acumulada del inmovilizado intangible
			281 Amortización acumulada del inmovilizado material
			300 Mercaderías
			400 Proveedores
			410 Acreedores por prestaciones de servicios
			430 Clientes
			436 Clientes de dudoso cobro
			438 Anticipos de clientes
			465 Remuneraciones pendientes de pago
			472 Hacienda Pública, IVA soportado
			473 Hacienda Pública, retenciones y pagos a cuenta
			4700 Hacienda Pública, deudora por IVA
			4750 Hacienda Pública, acreedora por IVA
			4751 Hacienda Pública, acreedora por retenciones practicadas
			4752 Hacienda Pública, acreedora por impuesto sobre sociedades
			476 Organismos de la Seguridad Social, acreedores
			477 Hacienda Pública, IVA repercutido
			490 Deterioro de valor de créditos por operaciones comerciales
			520 Deudas a corto plazo con entidades de crédito
			523 Proveedores de inmovilizado a corto plazo
			551 Cuenta corriente con socios y administradores
			555 Partidas pendientes de aplicación
			570 Caja
			572 Bancos
			600 Compras de mercaderías
			602 Compras de otros aprovisionamientos
			606 Descuentos sobre compras por pronto pago
			607 Trabajos realizados por otras empresas
			608 Devoluciones de compras
			610 Variación de existencias de mercaderías
			621 Arrendamientos y cánones
			622 Reparaciones y conservación
			623 Servicios de profesionales independientes
			624 Transportes
			625 Primas de seguros
			626 Servicios bancarios y similares
			627 Publicidad, propaganda y relaciones públicas
			628 Suministros
			629 Otros servicios
			6300 Impuesto corriente
			631 Otros tributos
			640 Sueldos y salarios
			642 Seguridad Social a cargo de la empresa
			649 Otros gastos sociales
			650 Pérdidas de créditos comerciales incobrables
			662 Intereses de deudas
			669 Otros gastos financieros
			678 Gastos excepcionales
			680 Amortización del inmovilizado intangible
			681 Amortización del inmovilizado material
			694 Pérdidas por deterioro de créditos por operaciones comerciales
			700 Ventas de mercaderías
			705 Prestaciones de servicios
			706 Descuentos sobre ventas por pronto pago
			708 Devoluciones de ventas
			752 Ingresos por arrendamientos
			759 Ingresos por servicios diversos
			769 Otros ingresos financieros
			778 Ingresos excepcionales
			""");

	private ChartOfAccounts() {
	}

	private static Map<String, String> parse(String lines) {
		var accounts = new LinkedHashMap<String, String>();
		lines.lines().forEach(line -> {
			int space = line.indexOf(' ');
			accounts.put(line.substring(0, space), line.substring(space + 1));
		});
		return Collections.unmodifiableMap(accounts);
	}

}
