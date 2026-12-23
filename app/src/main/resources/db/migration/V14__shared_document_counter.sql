-- Numeración de presupuestos, pedidos, albaranes y demás documentos internos (paso 3.1, ADR 0011): un contador por prefijo
-- y ejercicio. Las facturas emitidas siguen con la suya (invoicing.invoice_counter), que no admite huecos.

CREATE TABLE shared.document_counter
(
  tenant_id   uuid       NOT NULL,
  prefix      varchar(4) NOT NULL,
  fiscal_year integer    NOT NULL,
  last_number integer    NOT NULL,
  CONSTRAINT document_counter_pk PRIMARY KEY (tenant_id, prefix, fiscal_year),
  CONSTRAINT document_counter_prefix CHECK (prefix ~ '^[A-Z]{1,4}$'),
  CONSTRAINT document_counter_positive CHECK (last_number > 0)
);

ALTER TABLE shared.document_counter ENABLE ROW LEVEL SECURITY;
ALTER TABLE shared.document_counter FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON shared.document_counter
  USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
