# 0010. Redondeo de los totales y numeración de las facturas

- **Estado:** Aceptado
- **Fecha:** 2026-12-01
- **Paso del planning:** 1.13, 1.14 y 1.16

## Contexto

Una factura tiene líneas con cantidad, precio y descuento, cada una con su tipo de IVA (y, si el cliente está en el
recargo de equivalencia, su recargo), y puede llevar una retención de IRPF sobre la suma de las bases. Hay dos formas
habituales de llegar a los céntimos:

1. **Por línea:** se redondea la cuota de cada línea y se suman las cuotas.
2. **Por tipo:** se redondea la base de cada línea, se suman las bases que comparten tipo y la cuota se calcula una sola
   vez sobre esa suma.

Las dos son válidas, pero difieren en algunos céntimos. La factura muestra un desglose por tipo de IVA (base, porcentaje
y cuota) y la cuota que se declara es la de ese desglose, así que lo coherente es que la cuota de cada tipo sea
exactamente su base por su porcentaje.

La numeración tiene que ser correlativa dentro de cada serie y ejercicio, sin huecos ni duplicados, aunque se emitan
facturas a la vez.

## Decisión

### Redondeo (por tipo)

- **Base de la línea:** `cantidad × precio × (1 − descuento)`, redondeada a céntimos (mitad hacia arriba) una vez.
- **Desglose:** las bases se agrupan por porcentaje de IVA y de recargo. La cuota de cada grupo es `base × porcentaje`,
  redondeada una vez; el recargo, igual, sobre la misma base.
- **Retención:** `suma de todas las bases × porcentaje`, redondeada una vez.
- **Total:** `bases + IVA + recargo − retención`, sin más redondeos.
- Nunca se redondea a 4 decimales y luego a 2.
- Los porcentajes son los del tramo vigente (paso 1.12) en la **fecha de la factura**. Al emitirla se guardan en cada
  línea y en el desglose, y después no se recalcula nada.

### Numeración

- Un contador por **serie y ejercicio** (`invoicing.invoice_counter`). El número se asigna al **emitir**: los
  borradores no consumen número.
- Se incrementa con `INSERT … ON CONFLICT DO UPDATE … RETURNING`, que bloquea la fila del contador hasta el final de la
  transacción, como un `SELECT … FOR UPDATE` seguido de `UPDATE`, pero en una sentencia y creando el contador del
  ejercicio si no existe. Si la emisión falla, la transacción se deshace y el número queda libre: no hay huecos.
- No se usan secuencias de PostgreSQL: no son transaccionales y dejan huecos.
- El ejercicio es el año de la fecha de la factura. El número completo es `{serie}{ejercicio}-{número con 5 cifras}`,
  por ejemplo `F2026-00001`.

### Huella

Al emitir se calcula una huella SHA-256 encadenada con la de la factura emitida anterior del tenant (número, fecha,
NIF del cliente, total y huella anterior). No es la huella de Verifactu, cuyo formato se fija en el hito 6 (ADR 0008),
pero deja el encadenamiento y su sitio. El eslabón anterior se lee con bloqueo de fila en `invoicing.invoice_chain`,
así dos emisiones simultáneas no encadenan con la misma factura.

## Consecuencias

- Una factura emitida es reproducible desde sus propios datos: PDF, desglose y totales no dependen de que los tipos
  impositivos o el cliente cambien después.
- La emisión serializa las del mismo tenant en dos puntos (contador de la serie y eslabón de la cadena). Para una pyme
  son milisegundos.
- El test de concurrencia del paso 1.14 lanza 50 emisiones a la vez y comprueba que salen los números del 1 al 50, sin
  huecos ni repetidos, y una cadena de huellas sin bifurcaciones.
