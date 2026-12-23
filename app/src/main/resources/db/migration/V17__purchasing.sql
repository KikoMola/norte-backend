-- Compras (pasos 4.1 y 4.2): pedidos, recepciones y facturas de proveedor. Mismas columnas comunes que ventas (ADR 0011).

CREATE TABLE purchasing.purchase_order
(
  tenant_id              uuid           NOT NULL,
  id                     uuid           NOT NULL,
  number                 varchar(20)    NOT NULL,
  state                  varchar(10)    NOT NULL,
  receipt_status         varchar(10)    NOT NULL,
  party_id               uuid           NOT NULL,
  party_name             varchar(200)   NOT NULL,
  issue_date             date           NOT NULL,
  expected_date          date,
  equivalence_surcharge  boolean        NOT NULL,
  notes                  varchar(1000),
  total_base             numeric(19, 2) NOT NULL,
  total_vat              numeric(19, 2) NOT NULL,
  total_surcharge        numeric(19, 2) NOT NULL,
  total                  numeric(19, 2) NOT NULL,
  sent_at                timestamptz,
  sent_to                varchar(254),
  version                bigint         NOT NULL,
  created_at             timestamptz    NOT NULL,
  updated_at             timestamptz    NOT NULL,
  CONSTRAINT purchase_order_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT purchase_order_number_uk UNIQUE (tenant_id, number),
  CONSTRAINT purchase_order_state CHECK (state IN ('draft', 'sent', 'cancelled')),
  CONSTRAINT purchase_order_receipt CHECK (receipt_status IN ('pending', 'partial', 'done', 'not_needed')),
  CONSTRAINT purchase_order_party_fk FOREIGN KEY (tenant_id, party_id) REFERENCES parties.company (tenant_id, id)
);

CREATE TABLE purchasing.purchase_order_line
(
  tenant_id         uuid           NOT NULL,
  id                uuid           NOT NULL,
  order_id          uuid           NOT NULL,
  position          smallint       NOT NULL,
  product_id        uuid,
  description       varchar(1000)  NOT NULL,
  quantity          numeric(19, 4) NOT NULL,
  unit              varchar(10)    NOT NULL,
  unit_price        numeric(19, 4) NOT NULL,
  discount          numeric(7, 4)  NOT NULL,
  tax_type_id       uuid           NOT NULL,
  vat_rate          numeric(7, 4)  NOT NULL,
  surcharge_rate    numeric(7, 4)  NOT NULL,
  base              numeric(19, 2) NOT NULL,
  needs_receipt     boolean        NOT NULL,
  received_quantity numeric(19, 4) NOT NULL DEFAULT 0,
  CONSTRAINT purchase_order_line_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT purchase_order_line_quantity CHECK (quantity > 0),
  CONSTRAINT purchase_order_line_received CHECK (received_quantity BETWEEN 0 AND quantity),
  CONSTRAINT purchase_order_line_order_fk FOREIGN KEY (tenant_id, order_id)
    REFERENCES purchasing.purchase_order (tenant_id, id) ON DELETE CASCADE
);

CREATE TABLE purchasing.goods_receipt
(
  tenant_id          uuid         NOT NULL,
  id                 uuid         NOT NULL,
  number             varchar(20)  NOT NULL,
  voided             boolean      NOT NULL DEFAULT false,
  order_id           uuid         NOT NULL,
  party_id           uuid         NOT NULL,
  party_name         varchar(200) NOT NULL,
  issue_date         date         NOT NULL,
  supplier_reference varchar(60),
  notes              varchar(1000),
  version            bigint       NOT NULL,
  created_at         timestamptz  NOT NULL,
  CONSTRAINT goods_receipt_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT goods_receipt_number_uk UNIQUE (tenant_id, number),
  CONSTRAINT goods_receipt_order_fk FOREIGN KEY (tenant_id, order_id) REFERENCES purchasing.purchase_order (tenant_id, id)
);

CREATE TABLE purchasing.goods_receipt_line
(
  tenant_id     uuid           NOT NULL,
  id            uuid           NOT NULL,
  receipt_id    uuid           NOT NULL,
  position      smallint       NOT NULL,
  order_line_id uuid           NOT NULL,
  product_id    uuid,
  description   varchar(1000)  NOT NULL,
  unit          varchar(10)    NOT NULL,
  quantity      numeric(19, 4) NOT NULL,
  CONSTRAINT goods_receipt_line_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT goods_receipt_line_quantity CHECK (quantity > 0),
  CONSTRAINT goods_receipt_line_receipt_fk FOREIGN KEY (tenant_id, receipt_id)
    REFERENCES purchasing.goods_receipt (tenant_id, id) ON DELETE CASCADE,
  CONSTRAINT goods_receipt_line_order_fk FOREIGN KEY (tenant_id, order_line_id)
    REFERENCES purchasing.purchase_order_line (tenant_id, id)
);

CREATE TABLE purchasing.supplier_invoice
(
  tenant_id               uuid           NOT NULL,
  id                      uuid           NOT NULL,
  -- Nuestro número de registro; el de la factura es supplier_number.
  number                  varchar(20)    NOT NULL,
  status                  varchar(10)    NOT NULL,
  party_id                uuid           NOT NULL,
  party_name              varchar(200)   NOT NULL,
  supplier_number         varchar(60)    NOT NULL,
  issue_date              date           NOT NULL,
  purchase_order_id       uuid,
  payment_method_id       uuid,
  withholding_tax_type_id uuid,
  withholding_rate        numeric(7, 4),
  equivalence_surcharge   boolean        NOT NULL,
  notes                   varchar(1000),
  total_base              numeric(19, 2) NOT NULL,
  total_vat               numeric(19, 2) NOT NULL,
  total_surcharge         numeric(19, 2) NOT NULL,
  total_withholding       numeric(19, 2) NOT NULL,
  total                   numeric(19, 2) NOT NULL,
  paid_total              numeric(19, 2) NOT NULL DEFAULT 0,
  registered_at           timestamptz,
  version                 bigint         NOT NULL,
  created_at              timestamptz    NOT NULL,
  updated_at              timestamptz    NOT NULL,
  CONSTRAINT supplier_invoice_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT supplier_invoice_number_uk UNIQUE (tenant_id, number),
  CONSTRAINT supplier_invoice_status CHECK (status IN ('draft', 'registered', 'voided')),
  CONSTRAINT supplier_invoice_paid CHECK (paid_total BETWEEN 0 AND total),
  CONSTRAINT supplier_invoice_party_fk FOREIGN KEY (tenant_id, party_id) REFERENCES parties.company (tenant_id, id),
  CONSTRAINT supplier_invoice_order_fk FOREIGN KEY (tenant_id, purchase_order_id)
    REFERENCES purchasing.purchase_order (tenant_id, id)
);

-- La misma factura no se registra dos veces; una anulada no cuenta.
CREATE UNIQUE INDEX supplier_invoice_supplier_number_uk
  ON purchasing.supplier_invoice (tenant_id, party_id, upper(supplier_number)) WHERE status <> 'voided';

CREATE TABLE purchasing.supplier_invoice_line
(
  tenant_id      uuid           NOT NULL,
  id             uuid           NOT NULL,
  invoice_id     uuid           NOT NULL,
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
  CONSTRAINT supplier_invoice_line_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT supplier_invoice_line_invoice_fk FOREIGN KEY (tenant_id, invoice_id)
    REFERENCES purchasing.supplier_invoice (tenant_id, id) ON DELETE CASCADE
);

CREATE TABLE purchasing.supplier_invoice_due
(
  tenant_id  uuid           NOT NULL,
  id         uuid           NOT NULL,
  invoice_id uuid           NOT NULL,
  position   smallint       NOT NULL,
  due_date   date           NOT NULL,
  amount     numeric(19, 2) NOT NULL,
  CONSTRAINT supplier_invoice_due_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT supplier_invoice_due_invoice_fk FOREIGN KEY (tenant_id, invoice_id)
    REFERENCES purchasing.supplier_invoice (tenant_id, id) ON DELETE CASCADE
);

CREATE TABLE purchasing.supplier_payment
(
  tenant_id         uuid           NOT NULL,
  id                uuid           NOT NULL,
  invoice_id        uuid           NOT NULL,
  paid_on           date           NOT NULL,
  amount            numeric(19, 2) NOT NULL,
  payment_method_id uuid,
  note              varchar(200),
  created_at        timestamptz    NOT NULL,
  CONSTRAINT supplier_payment_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT supplier_payment_amount CHECK (amount > 0),
  CONSTRAINT supplier_payment_invoice_fk FOREIGN KEY (tenant_id, invoice_id)
    REFERENCES purchasing.supplier_invoice (tenant_id, id)
);

CREATE INDEX purchase_order_date_idx ON purchasing.purchase_order (tenant_id, issue_date DESC, created_at DESC, id DESC);
CREATE INDEX purchase_order_line_order_idx ON purchasing.purchase_order_line (tenant_id, order_id, position);
CREATE INDEX purchase_order_line_product_idx ON purchasing.purchase_order_line (tenant_id, product_id) WHERE needs_receipt;
CREATE INDEX goods_receipt_order_idx ON purchasing.goods_receipt (tenant_id, order_id);
CREATE INDEX goods_receipt_date_idx ON purchasing.goods_receipt (tenant_id, issue_date DESC, created_at DESC, id DESC);
CREATE INDEX goods_receipt_line_receipt_idx ON purchasing.goods_receipt_line (tenant_id, receipt_id, position);
CREATE INDEX supplier_invoice_date_idx ON purchasing.supplier_invoice (tenant_id, issue_date DESC, created_at DESC, id DESC);
CREATE INDEX supplier_invoice_order_idx ON purchasing.supplier_invoice (tenant_id, purchase_order_id);
CREATE INDEX supplier_invoice_line_invoice_idx ON purchasing.supplier_invoice_line (tenant_id, invoice_id, position);
CREATE INDEX supplier_invoice_due_invoice_idx ON purchasing.supplier_invoice_due (tenant_id, invoice_id, position);
CREATE INDEX supplier_payment_invoice_idx ON purchasing.supplier_payment (tenant_id, invoice_id, paid_on);

DO $$
DECLARE
  tbl text;
BEGIN
  FOREACH tbl IN ARRAY ARRAY['purchase_order', 'purchase_order_line', 'goods_receipt', 'goods_receipt_line',
    'supplier_invoice', 'supplier_invoice_line', 'supplier_invoice_due', 'supplier_payment']
  LOOP
    EXECUTE format('ALTER TABLE purchasing.%I ENABLE ROW LEVEL SECURITY', tbl);
    EXECUTE format('ALTER TABLE purchasing.%I FORCE ROW LEVEL SECURITY', tbl);
    EXECUTE format('CREATE POLICY tenant_isolation ON purchasing.%I '
                   'USING (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid) '
                   'WITH CHECK (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid)', tbl);
  END LOOP;
END
$$;
