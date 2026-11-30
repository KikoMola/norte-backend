-- Catálogo simple (paso 1.11): productos y servicios con referencia, precio, tipo de IVA y unidad. Sin stock ni
-- tarifas todavía (hito 3).
--  * El tipo de IVA es una referencia al tipo impositivo (paso 1.12), no un porcentaje: si la ley cambia el 21 %, el
--    producto no se toca y la factura toma el porcentaje vigente en su fecha.
--  * Un producto no se borra: se archiva. Las facturas emitidas guardan su propia copia de los datos de la línea.

CREATE TABLE catalog.product
(
  tenant_id   uuid           NOT NULL,
  id          uuid           NOT NULL,
  kind        varchar(10)    NOT NULL,
  reference   varchar(30)    NOT NULL,
  name        varchar(200)   NOT NULL,
  description varchar(1000),
  unit        varchar(10)    NOT NULL,
  -- En euros, sin impuestos.
  unit_price  numeric(19, 4) NOT NULL,
  tax_type_id uuid           NOT NULL,
  archived    boolean        NOT NULL DEFAULT false,
  version     bigint         NOT NULL,
  created_at  timestamptz    NOT NULL,
  updated_at  timestamptz    NOT NULL,
  CONSTRAINT product_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT product_reference_uk UNIQUE (tenant_id, reference),
  CONSTRAINT product_tax_type_fk FOREIGN KEY (tenant_id, tax_type_id) REFERENCES shared.tax_type (tenant_id, id),
  CONSTRAINT product_kind CHECK (kind IN ('product', 'service')),
  CONSTRAINT product_unit CHECK (unit IN ('unit', 'hour', 'day', 'month', 'kg', 'km', 'm', 'm2', 'l')),
  CONSTRAINT product_reference_not_blank CHECK (length(btrim(reference)) > 0),
  CONSTRAINT product_name_not_blank CHECK (length(btrim(name)) > 0),
  CONSTRAINT product_unit_price_positive CHECK (unit_price >= 0)
);

-- Listado por nombre (con el id para desempatar el cursor) y búsqueda libre por nombre o referencia.
CREATE INDEX product_name_idx ON catalog.product (tenant_id, archived, name, id);
CREATE INDEX product_name_trgm_idx ON catalog.product USING gin (tenant_id, lower(name) gin_trgm_ops);
CREATE INDEX product_reference_trgm_idx ON catalog.product USING gin (tenant_id, reference gin_trgm_ops);

CREATE TABLE catalog.product_aud
(
  tenant_id   uuid     NOT NULL,
  id          uuid     NOT NULL,
  rev         bigint   NOT NULL,
  revtype     smallint NOT NULL,
  kind        varchar(10),
  reference   varchar(30),
  name        varchar(200),
  description varchar(1000),
  unit        varchar(10),
  unit_price  numeric(19, 4),
  tax_type_id uuid,
  archived    boolean,
  created_at  timestamptz,
  updated_at  timestamptz,
  CONSTRAINT product_aud_pk PRIMARY KEY (tenant_id, id, rev),
  CONSTRAINT product_aud_revision_fk FOREIGN KEY (tenant_id, rev) REFERENCES shared.revision (tenant_id, id)
);

CREATE INDEX product_aud_history_idx ON catalog.product_aud (tenant_id, id, rev DESC);

DO $$
DECLARE
  tbl text;
BEGIN
  FOREACH tbl IN ARRAY ARRAY['catalog.product', 'catalog.product_aud']
  LOOP
    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', tbl);
    EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', tbl);
    EXECUTE format('CREATE POLICY tenant_isolation ON %s '
                   'USING (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid) '
                   'WITH CHECK (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid)', tbl);
  END LOOP;
END
$$;
