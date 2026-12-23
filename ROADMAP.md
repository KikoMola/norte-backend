# Hoja de ruta

Qué hace Norte, por hitos. Los hitos 0 a 2 venían de la primera planificación; el alcance del 3 en adelante se ha
deducido de las pistas que ya estaban en el código (módulos vacíos, eventos sin oyentes, glosario y ADR). Los números
de paso son los que citan los commits.

| Hito | Contenido | Estado |
| --- | --- | --- |
| 0 | Cimientos: contrato, tenants con RLS, sesión con BFF, CI, sistema de diseño | Hecho |
| 1 | Empresas, catálogo, ajustes y facturación básica | Hecho |
| 2 | CRM: contactos, oportunidades, actividades y paleta de comandos | Hecho |
| 3 | Ventas | En curso |
| 4 | Compras y tesorería | Pendiente |
| 5 | Contabilidad | Pendiente |
| 6 | Verifactu, factura electrónica y rectificativas | **Fuera de alcance** |
| 7 | Inventario | Pendiente |
| 8 | Recursos humanos | Fuera de alcance |
| 9 | Escalado y Kubernetes | Fuera de alcance |

## 3 · Ventas

- **3.1** Núcleo común de documentos: líneas, totales y numeración ([ADR 0011](docs/adr/0011-nucleo-de-documentos.md)).
- **3.2** Familias de productos y tarifas: descuento general, por familia o precio por producto, y sus clientes.
- **3.3** Presupuestos: borrador, envío por correo con PDF, aceptación, rechazo y caducidad. Se pueden crear desde una
  oportunidad ganada.
- **3.4** Pedidos de venta: al aceptar un presupuesto o directos, con entregas y facturación parciales.
- **3.5** Albaranes: entregas de un pedido, con PDF y anulación.
- **3.6** Del pedido al borrador de factura: lo entregado y los servicios, sin facturar dos veces lo mismo.

## 4 · Compras y tesorería

- **4.1** Pedidos de compra y recepciones parciales.
- **4.2** Facturas de proveedor: registro, vencimientos y pagos.
- **4.3** Vencimientos de cobro y de pago en un solo sitio, con previsión de caja.
- **4.4** Cuentas bancarias, mandatos y remesas de recibos (fichero SEPA `pain.008`).
- **4.5** Extractos (Norma 43) y conciliación bancaria con propuestas.

## 5 · Contabilidad

- **5.1** Plan contable inicial, basado en el PGC de pymes.
- **5.2** Asientos automáticos de facturas, cobros, compras y pagos, y asientos manuales.
- **5.3** Libro diario, libro mayor y balance de sumas y saldos.
- **5.4** Cierre de periodos y de ejercicio (regularización, cierre y apertura).

## 7 · Inventario

- **7.1** Almacenes, movimientos y saldos.
- **7.2** Entradas por recepción y salidas por albarán, automáticas.
- **7.3** Reservas de los pedidos confirmados, regularizaciones y traspasos.

## Por qué hay hitos fuera

- **6 · Normativa de facturación.** Verifactu, factura electrónica y rectificativas tienen consecuencias legales. No se
  hacen sin alguien experto en la materia. Por lo mismo, tampoco hay modelos de la AEAT (303, 111, 347). La factura
  emitida sigue siendo inmutable y con su huella (ADR 0008 y 0010), así que añadirlo después no obliga a rehacer nada.
- **8 · Recursos humanos.** El registro de jornada y las ausencias también tienen normativa propia, y no aportan nada
  a un flujo de ventas, compras y contabilidad.
- **9 · Escalado.** Un servidor con Docker Compose es suficiente para lo que es este proyecto (ADR 0007).
