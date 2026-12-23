-- Inventario (hito 7): almacenes, movimientos y saldos. El saldo es la suma de los movimientos, guardada aparte.

CREATE TABLE inventory.warehouse
(
  tenant_id  uuid         NOT NULL,
  id         uuid         NOT NULL,
  name       varchar(100) NOT NULL,
  address    varchar(200),
  is_default boolean      NOT NULL,
  archived   boolean      NOT NULL,
  version    bigint       NOT NULL,
  created_at timestamptz  NOT NULL,
  updated_at timestamptz  NOT NULL,
  CONSTRAINT warehouse_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT warehouse_default CHECK (NOT (is_default AND archived))
);

CREATE UNIQUE INDEX warehouse_default_uk ON inventory.warehouse (tenant_id) WHERE is_default;
CREATE UNIQUE INDEX warehouse_name_uk ON inventory.warehouse (tenant_id, lower(name));

CREATE TABLE inventory.stock_movement
(
  tenant_id       uuid           NOT NULL,
  id              uuid           NOT NULL,
  warehouse_id    uuid           NOT NULL,
  product_id      uuid           NOT NULL,
  issue_date      date           NOT NULL,
  kind            varchar(10)    NOT NULL,
  quantity        numeric(19, 4) NOT NULL,
  -- La recepción o el albarán. Si se anula, otro movimiento con voided lo deshace.
  document_id     uuid,
  document_number varchar(20),
  voided          boolean        NOT NULL DEFAULT false,
  note            varchar(200),
  created_at      timestamptz    NOT NULL,
  CONSTRAINT stock_movement_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT stock_movement_quantity CHECK (quantity <> 0),
  CONSTRAINT stock_movement_kind CHECK (kind IN ('receipt', 'delivery', 'adjustment', 'transfer')),
  CONSTRAINT stock_movement_document CHECK ((kind IN ('receipt', 'delivery')) = (document_id IS NOT NULL)),
  CONSTRAINT stock_movement_warehouse_fk FOREIGN KEY (tenant_id, warehouse_id)
    REFERENCES inventory.warehouse (tenant_id, id),
  CONSTRAINT stock_movement_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES catalog.product (tenant_id, id)
);

-- Un documento mueve cada producto una sola vez, y se deshace una sola vez.
CREATE UNIQUE INDEX stock_movement_document_uk
  ON inventory.stock_movement (tenant_id, document_id, product_id, voided) WHERE document_id IS NOT NULL;
CREATE INDEX stock_movement_date_idx ON inventory.stock_movement (tenant_id, issue_date DESC, created_at DESC, id DESC);
CREATE INDEX stock_movement_product_idx ON inventory.stock_movement (tenant_id, product_id, issue_date DESC);

CREATE TABLE inventory.stock_balance
(
  tenant_id    uuid           NOT NULL,
  warehouse_id uuid           NOT NULL,
  product_id   uuid           NOT NULL,
  quantity     numeric(19, 4) NOT NULL,
  CONSTRAINT stock_balance_pk PRIMARY KEY (tenant_id, product_id, warehouse_id),
  CONSTRAINT stock_balance_warehouse_fk FOREIGN KEY (tenant_id, warehouse_id)
    REFERENCES inventory.warehouse (tenant_id, id),
  CONSTRAINT stock_balance_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES catalog.product (tenant_id, id)
);

DO $$
DECLARE
  tbl text;
BEGIN
  FOREACH tbl IN ARRAY ARRAY['warehouse', 'stock_movement', 'stock_balance']
  LOOP
    EXECUTE format('ALTER TABLE inventory.%I ENABLE ROW LEVEL SECURITY', tbl);
    EXECUTE format('ALTER TABLE inventory.%I FORCE ROW LEVEL SECURITY', tbl);
    EXECUTE format('CREATE POLICY tenant_isolation ON inventory.%I '
                   'USING (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid) '
                   'WITH CHECK (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid)', tbl);
  END LOOP;
END
$$;
