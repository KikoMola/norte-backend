# 0011. Núcleo común de documentos

- **Estado:** Aceptado
- **Fecha:** 2026-12-23
- **Paso del planning:** 3.1, 3.3 a 3.6, 4.1 y 4.2

## Contexto

Presupuestos, pedidos, facturas emitidas, pedidos de compra y facturas de proveedor llevan lo mismo: líneas con
cantidad, precio, descuento e IVA, un desglose y unos totales. Hasta ahora ese cálculo vivía dentro de `invoicing`, y
los módulos no pueden usar los internos de otro (Spring Modulith).

## Decisión

- **Cálculo único.** `DocumentCalculator`, `LineData` y `DocumentLine` viven en `shared.domain.pricing`, y la validación
  y los porcentajes vigentes en `shared.application.pricing.LinePricing`. El redondeo es el del
  [ADR 0010](0010-redondeo-y-numeracion-de-facturas.md) para todos: un presupuesto aceptado factura exactamente lo que
  decía.
- **Una tabla de líneas por documento**, no una genérica: cada una tiene sus columnas propias (lo entregado, lo
  recibido) y su clave ajena.
- **Dos numeraciones.** La de facturas emitidas sigue siendo la de su serie, sin huecos y con huella. El resto usa
  `shared.document_counter`: prefijo y ejercicio (`P2026-00001`), al crear el documento. Un borrador borrado deja un
  hueco, y en estos documentos da igual.
- **Los módulos se hablan en una dirección.** `sales` y `purchasing` no conocen a `treasury`, `accounting` ni
  `inventory`: publican un evento con el identificador y estos piden los datos por la interfaz pública del módulo que
  lo publica. Los oyentes son asíncronos e idempotentes, porque un evento se puede entregar más de una vez.

## Consecuencias

- Tesorería, contabilidad e inventario van unos instantes por detrás del documento que los provoca. A cambio, un
  fallo suyo no impide emitir una factura, y el evento se reintenta (paso 2.2).
- El dato manda en un solo sitio: lo cobrado de una factura es de `invoicing` aunque se cobre desde una remesa.
  Tesorería guarda una proyección que puede rehacer.

## Alternativas descartadas

- **Copiar el cálculo en cada módulo.** Es lo que evitaría tocar `invoicing`, pero dos copias del redondeo acaban
  dando dos totales distintos.
- **Una tabla única de documentos con un tipo.** Menos tablas, pero con la mitad de las columnas vacías en cada fila y
  sin claves ajenas que protejan nada.
- **Oyentes síncronos, en la misma transacción.** La interfaz lo vería todo al momento, pero un error al contabilizar
  impediría emitir.
