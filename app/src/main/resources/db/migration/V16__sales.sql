-- Ventas (hito 3): presupuestos, pedidos y albaranes. Las líneas repiten las columnas comunes a todos los documentos
-- (ADR 0011); las referencias a productos y tipos de IVA no llevan clave ajena: el documento conserva lo que se acordó.

CREATE TABLE sales.quote
(
  tenant_id              uuid           NOT NULL,
  id                     uuid           NOT NULL,
  number                 varchar(20)    NOT NULL,
  status                 varchar(10)    NOT NULL,
  party_id               uuid           NOT NULL,
  -- Nombre al guardar, para listar y buscar.
  party_name             varchar(200)   NOT NULL,
  issue_date             date           NOT NULL,
  valid_until            date           NOT NULL,
  opportunity_id         uuid,
  equivalence_surcharge  boolean        NOT NULL,
  notes                  varchar(1000),
  total_base             numeric(19, 2) NOT NULL,
  total_vat              numeric(19, 2) NOT NULL,
  total_surcharge        numeric(19, 2) NOT NULL,
  total                  numeric(19, 2) NOT NULL,
  rejection_reason       varchar(500),
  sent_at                timestamptz,
  sent_to                varchar(254),
  closed_at              timestamptz,
  version                bigint         NOT NULL,
  created_at             timestamptz    NOT NULL,
  updated_at             timestamptz    NOT NULL,
  CONSTRAINT quote_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT quote_number_uk UNIQUE (tenant_id, number),
  CONSTRAINT quote_status CHECK (status IN ('draft', 'sent', 'accepted', 'rejected')),
  CONSTRAINT quote_valid_until CHECK (valid_until >= issue_date),
  CONSTRAINT quote_closed CHECK ((closed_at IS NOT NULL) = (status IN ('accepted', 'rejected'))),
  CONSTRAINT quote_party_fk FOREIGN KEY (tenant_id, party_id) REFERENCES parties.company (tenant_id, id)
);

CREATE TABLE sales.quote_line
(
  tenant_id      uuid           NOT NULL,
  id             uuid           NOT NULL,
  quote_id       uuid           NOT NULL,
  position       smallint       NOT NULL,
  product_id     uuid,
  description    varchar(1000)  NOT NULL,
  quantity       numeric(19, 4) NOT NULL,
  unit           varchar(10)    NOT NULL,
  unit_price     numeric(19, 4) NOT NULL,
  discount       numeric(7, 4)  NOT NULL,
  tax_type_id    uuid           NOT NULL,
  vat_rate       numeric(7, 4)  NOT NULL,
  surcharge_rate numeric(7, 4)  NOT NULL,
  base           numeric(19, 2) NOT NULL,
  CONSTRAINT quote_line_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT quote_line_quantity CHECK (quantity > 0),
  CONSTRAINT quote_line_quote_fk FOREIGN KEY (tenant_id, quote_id) REFERENCES sales.quote (tenant_id, id) ON DELETE CASCADE
);

CREATE TABLE sales.sales_order
(
  tenant_id              uuid           NOT NULL,
  id                     uuid           NOT NULL,
  number                 varchar(20)    NOT NULL,
  cancelled              boolean        NOT NULL DEFAULT false,
  -- Resumen de sus líneas, guardado para filtrar el listado.
  delivery_status        varchar(10)    NOT NULL,
  invoicing_status       varchar(10)    NOT NULL,
  -- Si hay algo que facturar ya: entregado sin facturar o servicios.
  invoiceable            boolean        NOT NULL,
  party_id               uuid           NOT NULL,
  party_name             varchar(200)   NOT NULL,
  issue_date             date           NOT NULL,
  expected_date          date,
  customer_reference     varchar(60),
  quote_id               uuid,
  equivalence_surcharge  boolean        NOT NULL,
  notes                  varchar(1000),
  total_base             numeric(19, 2) NOT NULL,
  total_vat              numeric(19, 2) NOT NULL,
  total_surcharge        numeric(19, 2) NOT NULL,
  total                  numeric(19, 2) NOT NULL,
  version                bigint         NOT NULL,
  created_at             timestamptz    NOT NULL,
  updated_at             timestamptz    NOT NULL,
  CONSTRAINT sales_order_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT sales_order_number_uk UNIQUE (tenant_id, number),
  CONSTRAINT sales_order_quote_uk UNIQUE (tenant_id, quote_id),
  CONSTRAINT sales_order_delivery CHECK (delivery_status IN ('pending', 'partial', 'done', 'not_needed')),
  CONSTRAINT sales_order_invoicing CHECK (invoicing_status IN ('pending', 'partial', 'done')),
  CONSTRAINT sales_order_party_fk FOREIGN KEY (tenant_id, party_id) REFERENCES parties.company (tenant_id, id),
  CONSTRAINT sales_order_quote_fk FOREIGN KEY (tenant_id, quote_id) REFERENCES sales.quote (tenant_id, id)
);

CREATE TABLE sales.sales_order_line
(
  tenant_id          uuid           NOT NULL,
  id                 uuid           NOT NULL,
  order_id           uuid           NOT NULL,
  position           smallint       NOT NULL,
  product_id         uuid,
  description        varchar(1000)  NOT NULL,
  quantity           numeric(19, 4) NOT NULL,
  unit               varchar(10)    NOT NULL,
  unit_price         numeric(19, 4) NOT NULL,
  discount           numeric(7, 4)  NOT NULL,
  tax_type_id        uuid           NOT NULL,
  vat_rate           numeric(7, 4)  NOT NULL,
  surcharge_rate     numeric(7, 4)  NOT NULL,
  base               numeric(19, 2) NOT NULL,
  needs_delivery     boolean        NOT NULL,
  delivered_quantity numeric(19, 4) NOT NULL DEFAULT 0,
  invoiced_quantity  numeric(19, 4) NOT NULL DEFAULT 0,
  CONSTRAINT sales_order_line_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT sales_order_line_quantity CHECK (quantity > 0),
  CONSTRAINT sales_order_line_delivered CHECK (delivered_quantity BETWEEN 0 AND quantity),
  CONSTRAINT sales_order_line_invoiced CHECK (invoiced_quantity BETWEEN 0 AND quantity),
  CONSTRAINT sales_order_line_order_fk FOREIGN KEY (tenant_id, order_id)
    REFERENCES sales.sales_order (tenant_id, id) ON DELETE CASCADE
);

CREATE TABLE sales.delivery_note
(
  tenant_id     uuid         NOT NULL,
  id            uuid         NOT NULL,
  number        varchar(20)  NOT NULL,
  voided        boolean      NOT NULL DEFAULT false,
  order_id      uuid         NOT NULL,
  party_id      uuid         NOT NULL,
  party_name    varchar(200) NOT NULL,
  -- La dirección del cliente al entregar.
  address_line1 varchar(200),
  address_line2 varchar(200),
  postal_code   varchar(16),
  city          varchar(100),
  province      varchar(100),
  country       char(2),
  issue_date    date         NOT NULL,
  notes         varchar(1000),
  version       bigint       NOT NULL,
  created_at    timestamptz  NOT NULL,
  CONSTRAINT delivery_note_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT delivery_note_number_uk UNIQUE (tenant_id, number),
  CONSTRAINT delivery_note_order_fk FOREIGN KEY (tenant_id, order_id) REFERENCES sales.sales_order (tenant_id, id)
);

CREATE TABLE sales.delivery_note_line
(
  tenant_id        uuid           NOT NULL,
  id               uuid           NOT NULL,
  delivery_note_id uuid           NOT NULL,
  position         smallint       NOT NULL,
  order_line_id    uuid           NOT NULL,
  product_id       uuid,
  description      varchar(1000)  NOT NULL,
  unit             varchar(10)    NOT NULL,
  quantity         numeric(19, 4) NOT NULL,
  CONSTRAINT delivery_note_line_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT delivery_note_line_quantity CHECK (quantity > 0),
  CONSTRAINT delivery_note_line_note_fk FOREIGN KEY (tenant_id, delivery_note_id)
    REFERENCES sales.delivery_note (tenant_id, id) ON DELETE CASCADE,
  CONSTRAINT delivery_note_line_order_fk FOREIGN KEY (tenant_id, order_line_id)
    REFERENCES sales.sales_order_line (tenant_id, id)
);

-- Qué se ha llevado cada factura de cada línea; si el borrador se borra, se devuelve al pedido.
CREATE TABLE sales.invoiced_line
(
  tenant_id     uuid           NOT NULL,
  id            uuid           NOT NULL,
  order_id      uuid           NOT NULL,
  order_line_id uuid           NOT NULL,
  invoice_id    uuid           NOT NULL,
  quantity      numeric(19, 4) NOT NULL,
  CONSTRAINT invoiced_line_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT invoiced_line_quantity CHECK (quantity > 0),
  CONSTRAINT invoiced_line_order_fk FOREIGN KEY (tenant_id, order_line_id)
    REFERENCES sales.sales_order_line (tenant_id, id)
);

CREATE INDEX quote_order_idx ON sales.quote (tenant_id, issue_date DESC, created_at DESC, id DESC);
CREATE INDEX quote_party_idx ON sales.quote (tenant_id, party_id);
CREATE INDEX quote_line_quote_idx ON sales.quote_line (tenant_id, quote_id, position);
CREATE INDEX sales_order_order_idx ON sales.sales_order (tenant_id, issue_date DESC, created_at DESC, id DESC);
CREATE INDEX sales_order_party_idx ON sales.sales_order (tenant_id, party_id);
CREATE INDEX sales_order_line_order_idx ON sales.sales_order_line (tenant_id, order_id, position);
CREATE INDEX sales_order_line_product_idx ON sales.sales_order_line (tenant_id, product_id) WHERE needs_delivery;
CREATE INDEX delivery_note_order_idx ON sales.delivery_note (tenant_id, order_id);
CREATE INDEX delivery_note_date_idx ON sales.delivery_note (tenant_id, issue_date DESC, created_at DESC, id DESC);
CREATE INDEX delivery_note_line_note_idx ON sales.delivery_note_line (tenant_id, delivery_note_id, position);
CREATE INDEX invoiced_line_order_idx ON sales.invoiced_line (tenant_id, order_id);
CREATE INDEX invoiced_line_invoice_idx ON sales.invoiced_line (tenant_id, invoice_id);

DO $$
DECLARE
  tbl text;
BEGIN
  FOREACH tbl IN ARRAY ARRAY['quote', 'quote_line', 'sales_order', 'sales_order_line', 'delivery_note',
    'delivery_note_line', 'invoiced_line']
  LOOP
    EXECUTE format('ALTER TABLE sales.%I ENABLE ROW LEVEL SECURITY', tbl);
    EXECUTE format('ALTER TABLE sales.%I FORCE ROW LEVEL SECURITY', tbl);
    EXECUTE format('CREATE POLICY tenant_isolation ON sales.%I '
                   'USING (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid) '
                   'WITH CHECK (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid)', tbl);
  END LOOP;
END
$$;
