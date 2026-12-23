# Catálogo de errores

Todos los errores de la API son **Problem Details** (RFC 9457) con `Content-Type: application/problem+json` y el
esquema `Problem` de `api/openapi.yaml`:

```json
{
  "type": "https://norte.dev/problems/company-tax-id-duplicate",
  "title": "Ya existe una empresa con ese NIF",
  "status": 409,
  "code": "company.tax_id.duplicate",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736"
}
```

- `code` es **estable**: el frontend lo usa como clave de traducción y para decidir qué hacer. No se cambia nunca; si
  cambia el significado, se crea un código nuevo.
- `type` se deriva de `code` (puntos y guiones bajos pasan a guiones) bajo `https://norte.dev/problems/`.
- `traceId` permite encontrar la traza en Tempo (Grafana → Explore → Tempo → buscar por Trace ID).
- `title` y `message` están en español y son solo un texto por defecto.

Implementación: `com.norte.shared.api.problem.ProblemAdvice` (excepciones de la aplicación) y
`ProblemSecurityHandlers` / `TenantFilter` (errores de seguridad, antes de llegar a los controladores).

## Códigos generales

| Código | Estado | Cuándo |
| --- | --- | --- |
| `auth.unauthenticated` | 401 | No hay token, o el token no es válido: firma, emisor, caducidad o audiencia distinta de `norte-api`. |
| `auth.tenant_missing` | 401 | El token es válido pero no lleva un claim `tenant_id` con un UUID. |
| `auth.forbidden` | 403 | El usuario no tiene el permiso que exige el endpoint (`@RequiresPermission`). |
| `module.disabled` | 403 | El endpoint es de un módulo (`crm`, `invoicing`…) que el tenant no tiene contratado. |
| `validation` | 422 | Reglas de validación incumplidas. El detalle va en `errors[]`. |
| `request.malformed` | 400 | El cuerpo no es un JSON válido o no encaja con el esquema. |
| `request.invalid_parameter` | 400 | Un parámetro de consulta, cabecera o cursor no es válido (`limit` fuera de rango, `sort` no admitido, cursor manipulado o de otra ordenación). |
| `resource.not_found` | 404 | La ruta no existe. |
| `request.method_not_allowed` | 405 | Método HTTP no admitido en la ruta. |
| `request.not_acceptable` | 406 | No se puede responder en el formato pedido en `Accept`. |
| `request.unsupported_media_type` | 415 | `Content-Type` no admitido. |
| `request.invalid` | 4xx | Otro error del cliente detectado por Spring MVC. |
| `concurrency.conflict` | 409 | Otro usuario modificó el registro a la vez (bloqueo optimista con `@Version`). |
| `concurrency.precondition_failed` | 412 | El `If-Match` falta o no coincide con la versión actual: el recurso cambió desde que se leyó. Se compara dentro de la transacción que modifica (`StaleVersionException`). |
| `request.too_large` | 413 | El fichero subido pasa de 1 MB, el límite de cualquier subida. |
| `idempotency.key_reused` | 422 | La `Idempotency-Key` ya se usó con otra petición (otra ruta u otro cuerpo). |
| `idempotency.in_progress` | 409 | La petición original con esa `Idempotency-Key` aún se está procesando. |
| `internal` | 500 | Error inesperado. Se registra en el log con su `traceId`. |

## Códigos de `errors[]` (validación)

Cada elemento de `errors[]` tiene `field` (ruta del campo: `taxId`, `lines[2].quantity`), `code` y `message`.

| Código | Significado |
| --- | --- |
| `required` | Campo obligatorio ausente o vacío. |
| `length` | Longitud fuera de los límites del contrato. |
| `pattern` | No cumple el formato. |
| `email` | No es un email válido. |
| `min` / `max` | Valor numérico fuera de rango. |
| `invalid` | Otro error de formato. |
| `tax_id.invalid` | El NIF, NIE o CIF no es válido (formato o dígito de control). |
| `too_long` | Texto más largo de lo permitido. |
| `email.invalid` | El correo no es válido. |
| `phone.invalid` | El teléfono no es válido (cifras, espacios, paréntesis, guiones y `+` inicial; de 6 a 30). |
| `website.invalid` | La web no es válida. |
| `country.invalid` | El país no es un código ISO 3166-1 alfa-2. |
| `postal_code.invalid` | El código postal español no tiene 5 cifras o no empieza por 01 a 52. |
| `month.invalid` | El mes no va de 1 a 12. |
| `time_zone.invalid` | No es una zona horaria IANA de región (`Europe/Madrid`). |
| `language.unsupported` | El idioma no está disponible (`es`, `en`). |
| `logo.unsupported_type` | El logo no es PNG, JPEG ni WebP. Se mira el contenido, no la extensión. |
| `logo.too_large` | El logo pasa de 512 KB. |
| `amount.invalid` | El importe tiene más de 4 decimales o más de 15 cifras enteras. |
| `currency.unsupported` | La moneda no se admite en ese campo (el límite de crédito va en euros). |
| `company.kind.required` | La empresa no es ni cliente ni proveedor; tiene que ser al menos una cosa. |
| `contact.role.invalid` | La función del contacto no es una de las del contrato. |
| `contact.limit` | La empresa ya tiene 200 contactos. |
| `tax_type.kind.invalid` | La clase del tipo impositivo no es `vat` ni `withholding`. |
| `tax_type.kind.immutable` | Se intenta cambiar la clase de un tipo impositivo existente. |
| `tax_type.name.duplicate` | Ya hay un tipo impositivo con ese nombre (sin distinguir mayúsculas). |
| `tax_type.rates.size` | El tipo no tiene tramos o tiene más de 20. |
| `tax_rate.valid_from.duplicate` | Dos tramos del mismo tipo empiezan el mismo día. |
| `tax_rate.surcharge.not_vat` | Un tramo de retención lleva recargo de equivalencia (solo lo llevan los de IVA). |
| `rate.invalid` | El porcentaje no está entre 0 y 100 o tiene más de 4 decimales. |
| `payment_method.name.duplicate` | Ya hay una forma de pago con ese nombre (sin distinguir mayúsculas). |
| `payment_method.means.invalid` | El medio de pago no es uno de los del contrato. |
| `payment_method.installments.size` | La forma de pago no tiene vencimientos o tiene más de 12. |
| `payment_method.installments.total` | Los porcentajes de los vencimientos no suman 100. |
| `installment.days.invalid` | Los días del vencimiento no están entre 0 y 365. |
| `installment.days.order` | Un vencimiento no es posterior al anterior. |
| `installment.percentage.invalid` | El porcentaje del vencimiento no es mayor que 0 y hasta 100 con 2 decimales. |
| `payment_method.not_found` | En `paymentMethodId` de una empresa: la forma de pago no existe en el tenant. |
| `product.kind.invalid` | El tipo de producto no es `product` ni `service`. |
| `product.unit.invalid` | La unidad no es una de las del contrato. |
| `product.tax_type.invalid` | El `taxTypeId` no es un tipo de IVA del tenant (no existe, es de otro tenant o es una retención). |
| `currency.unsupported` | En `unitPrice.currency`, `amount.currency` o `creditLimit.currency`: el importe no va en euros. |
| `invoice.series.invalid` | La serie no existe o es de rectificativas. |
| `invoice.customer.invalid` | El cliente no existe o no está marcado como cliente. |
| `invoice.withholding.invalid` | `withholdingTaxTypeId` no es un tipo de retención del tenant. |
| `invoice.tax_rate.missing` | Un tipo de IVA o de retención no tiene tramo vigente en la fecha del documento. |
| `invoice.lines.size` | Más de 200 líneas. |
| `invoice.lines.empty` | El documento no tiene líneas (una factura puede no tenerlas hasta que se emite). |
| `invoice.line.quantity.invalid` | La cantidad es cero o tiene más de 4 decimales. |
| `invoice.payment_method.missing` | Al emitir: ni la factura ni la empresa tienen forma de pago y no hay una por defecto. |
| `invoice.email.missing` | Al enviar: el cliente o el proveedor no tiene correo y no se indica `to`. |
| `payment.before_issue` | El cobro es anterior a la fecha de la factura. |
| `payment.amount.invalid` | El cobro no es un importe mayor que cero en céntimos. |
| `payment.amount.exceeds` | El cobro pasa de lo que queda por cobrar. |

## Códigos por módulo

### shared

| Código | Estado | Cuándo |
| --- | --- | --- |
| `settings.not_found` | 404 | El tenant se dio de alta antes del paso 1.9 y no tiene ajustes: repetir `provision-tenant` los crea. |
| `tax_type.not_found` | 404 | El tipo impositivo no existe o es de otro tenant. |
| `payment_method.not_found` | 404 | La forma de pago no existe o es de otro tenant. |

### parties

| Código | Estado | Cuándo |
| --- | --- | --- |
| `company.not_found` | 404 | La empresa no existe **o es de otro tenant** (nunca 403, para no revelar que existe). |
| `company.tax_id.duplicate` | 409 | Ya hay una empresa con ese NIF en el tenant (al dar de alta o al editar). |
| `contact.not_found` | 404 | El contacto no existe, es de otra empresa o de otro tenant. |

### catalog

| Código | Estado | Cuándo |
| --- | --- | --- |
| `product.not_found` | 404 | El producto no existe o es de otro tenant. |
| `product.reference.duplicate` | 409 | Ya hay un producto con esa referencia en el tenant (sin distinguir mayúsculas). |
| `product_family.in_use` | 409 | Se quita una familia que tiene productos o reglas de tarifa. |
| `price_list.not_found` | 404 | La tarifa no existe o es de otro tenant. |

Validación (422, en `errors[]`): `product_family.name.duplicate`, `product_family.unknown`, `product_family.count`,
`price_list.name.duplicate`, `price_list.rules.size`, `price_list.rule.target` (hace falta un producto o una familia que
exista), `price_list.rule.duplicate` y `price_list.rule.value` (un precio o un descuento; una familia, solo descuento).

### sales

| Código | Estado | Cuándo |
| --- | --- | --- |
| `quote.not_found` | 404 | El presupuesto no existe o es de otro tenant. |
| `quote.closed` | 409 | Se intenta cambiar, enviar, aceptar o rechazar uno ya aceptado o rechazado. |
| `quote.not_draft` | 409 | Se intenta borrar un presupuesto ya enviado. |
| `sales_order.not_found` | 404 | El pedido no existe o es de otro tenant. |
| `sales_order.in_progress` | 409 | Se intenta cambiar o cancelar un pedido con algo entregado o facturado. |
| `sales_order.cancelled` | 409 | Se intenta entregar, facturar o cambiar un pedido cancelado. |
| `sales_order.nothing_to_invoice` | 409 | No hay nada entregado sin facturar ni servicios pendientes. |
| `delivery_note.not_found` | 404 | El albarán no existe o es de otro tenant. |
| `delivery_note.invoiced` | 409 | Se intenta anular un albarán ya facturado. |
| `delivery_note.voided` | 409 | El albarán ya está anulado. |

Validación (422, en `errors[]`): `quote.valid_until.before_date`, `quantity.negative`, `delivery.before_order`,
`order_line.unknown` (no es del pedido o está repetida) y `order_line.exceeds` (pasa de lo pendiente). Las líneas usan los
mismos códigos que las de una factura.

### invoicing

| Código | Estado | Cuándo |
| --- | --- | --- |
| `invoice.not_found` | 404 | La factura no existe o es de otro tenant. |
| `invoice.not_draft` | 409 | Se intenta cambiar, borrar o volver a emitir una factura emitida: se corrige con una rectificativa. |
| `invoice.not_issued` | 409 | Se pide el PDF, el envío o un cobro de un borrador. |
| `payment.not_found` | 404 | El cobro no existe o es de otra factura. |
| `mail.delivery_failed` | 502 | El servidor de correo no ha aceptado el mensaje; se puede reintentar. |

### purchasing

| Código | Estado | Cuándo |
| --- | --- | --- |
| `purchase_order.not_found` | 404 | El pedido de compra no existe o es de otro tenant. |
| `purchase_order.not_draft` | 409 | Se intenta borrar un pedido ya enviado. |
| `purchase_order.not_sent` | 409 | Se intenta recibir un pedido que sigue en borrador. |
| `purchase_order.in_progress` | 409 | Se intenta cambiar, cancelar o borrar un pedido con algo recibido o facturado. |
| `purchase_order.cancelled` | 409 | Se intenta enviar, cambiar o recibir un pedido cancelado. |
| `goods_receipt.not_found` | 404 | La recepción no existe o es de otro tenant. |
| `goods_receipt.voided` | 409 | La recepción ya está anulada. |
| `supplier_invoice.not_found` | 404 | La factura de proveedor no existe o es de otro tenant. |
| `supplier_invoice.number.duplicate` | 409 | Ya hay una factura de ese proveedor con ese número (las anuladas no cuentan). |
| `supplier_invoice.not_draft` | 409 | Se intenta cambiar, borrar o volver a registrar una factura ya registrada. |
| `supplier_invoice.not_registered` | 409 | Se intenta pagar o anular una factura que no está registrada. |
| `supplier_invoice.paid` | 409 | Se intenta anular una factura con pagos. |

Validación (422, en `errors[]`): `purchase.supplier.invalid` (no existe o no es proveedor) y
`supplier_invoice.order.invalid`. Los pagos usan los mismos códigos que los cobros de una factura.

### treasury

| Código | Estado | Cuándo |
| --- | --- | --- |
| `due_item.not_found` | 404 | El vencimiento no existe, es de otro tenant o no es de esa remesa. |
| `due_item.in_batch` | 409 | Se intenta cobrar a mano un vencimiento que está en una remesa sin cobrar. |
| `bank_account.not_found` | 404 | La cuenta no existe o es de otro tenant. |
| `bank_transaction.not_found` | 404 | El movimiento no existe o es de otro tenant. |
| `bank_transaction.not_pending` | 409 | Se intenta conciliar o apartar un movimiento ya conciliado o apartado. |
| `bank_transaction.pending` | 409 | Se intenta deshacer un movimiento que está pendiente. |
| `mandate.not_found` | 404 | El mandato no existe o es de otro tenant. |
| `mandate.revoked` | 409 | El mandato ya está revocado. |
| `batch.not_found` | 404 | La remesa no existe o es de otro tenant. |
| `batch.settled` | 409 | Se intenta borrar o cobrar una remesa ya cobrada. |
| `batch.item.changed` | 409 | Una factura de la remesa ya se ha cobrado por otro lado. |
| `batch.item.not_collected` | 409 | Se intenta devolver un recibo sin cobrar o ya devuelto. |
| `batch.reconciled` | 409 | La remesa ya está conciliada con otro movimiento. |
| `batch.returned` | 409 | No se puede deshacer una remesa con recibos devueltos. |
| `batch.creditor_id.missing` | 409, 422 | La cuenta no tiene identificador de acreedor. |

Validación (422, en `errors[]`): `bank_account.iban.duplicate`, `iban.invalid`, `bic.invalid`, `creditor_id.invalid`,
`bank_statement.invalid` (no es un Norma 43 correcto), `bank_statement.other_account`, `mandate.reference.duplicate`,
`mandate.reference.invalid`, `date.future`, `batch.charge_date.past`, `batch.item.invalid` (no es un cobro pendiente o
está en otra remesa), `batch.item.no_mandate`, `reconciliation.target`, `reconciliation.item.invalid` y
`reconciliation.amount.mismatch`.

### accounting

| Código | Estado | Cuándo |
| --- | --- | --- |
| `account.not_found` | 404 | La cuenta contable no existe o es de otro tenant. |
| `journal_entry.not_found` | 404 | El asiento no existe o es de otro tenant. |
| `journal_entry.not_manual` | 409 | Se intenta anular un asiento que no es manual: los automáticos se corrigen en su factura. |
| `journal_entry.reversed` | 409 | El asiento ya está anulado. |
| `fiscal_year.not_found` | 404 | No hay asientos en ese ejercicio. |
| `fiscal_year.closed` | 409 | El ejercicio ya está cerrado. |
| `fiscal_year.not_finished` | 409 | Se intenta cerrar un ejercicio que no ha terminado. |
| `fiscal_year.previous_open` | 409 | Antes hay que cerrar el ejercicio anterior. |

Validación (422, en `errors[]`): `account.code.invalid`, `account.code.duplicate`, `account.automatic` (no se puede
archivar), `journal_entry.lines.count`, `journal_entry.account.invalid`, `journal_entry.amount.invalid`,
`journal_entry.unbalanced`, `journal_entry.date.locked`, `period.invalid`, `accounting_lock.invalid` y
`accounting_lock.year_closed`.

### inventory

| Código | Estado | Cuándo |
| --- | --- | --- |
| `warehouse.not_found` | 404 | El almacén no existe o es de otro tenant. |
| `stock.product.not_found` | 404 | El producto no existe, es de otro tenant o no se almacena. |

Validación (422, en `errors[]`): `warehouse.name.duplicate`, `warehouse.default` (siempre hay uno principal, sin
archivar), `warehouse.not_empty`, `warehouse.invalid`, `stock.product.invalid`, `stock.insufficient` y
`stock_transfer.same_warehouse`.

### crm

| Código | Estado | Cuándo |
| --- | --- | --- |
| `opportunity.not_found` | 404 | La oportunidad no existe o es de otro tenant. |
| `opportunity.closed` | 409 | Se intenta cambiar, mover, ganar o perder una oportunidad ganada o perdida: antes hay que reabrirla. |
| `opportunity.not_closed` | 409 | Se intenta reabrir una oportunidad abierta. |
| `opportunity_stage.in_use` | 409 | Se quita una etapa que tiene oportunidades abiertas. |
| `activity.not_found` | 404 | La actividad no existe o es de otro tenant. |

Validación (422, en `errors[]`): `opportunity.company.invalid`, `opportunity.contact.invalid` (no es de la empresa),
`opportunity.owner.invalid` (no ha entrado nunca en Norte), `opportunity.stage.invalid`,
`opportunity.probability.invalid`, `opportunity.loss_reason.invalid`, `opportunity_stage.count` (entre 1 y 12),
`opportunity_stage.name.duplicate` y `opportunity_stage.unknown`. Actividades: `activity.kind.invalid`,
`activity.owner.invalid`, `activity.company.invalid`, `activity.contact.invalid`, `activity.contact.requires_company`,
`activity.opportunity.invalid`, `activity.opportunity.other_company` y `activity.link.required` (sin empresa, contacto
ni oportunidad).

## Añadir un código

1. Lanza una excepción de `com.norte.shared.domain.error` (`NotFoundException`, `ConflictException`,
   `ValidationException`, `ForbiddenException`, `StaleVersionException`) con un código `modulo.recurso.motivo` en minúsculas.
2. Añádelo a este catálogo en el mismo pull request.
3. Si el frontend debe mostrar un texto propio, añade la traducción con el código como clave.
