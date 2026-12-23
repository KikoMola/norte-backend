-- Familias de productos y tarifas de venta (paso 3.2).
--  * Una regla de tarifa es de un producto (con precio fijo o descuento) o de una familia (solo descuento). Lo que no
--    tenga regla usa el descuento general de la tarifa.
--  * Un cliente tiene como mucho una tarifa. Sin ella, paga el precio del catálogo.

CREATE TABLE catalog.product_family
(
  tenant_id uuid        NOT NULL,
  id        uuid        NOT NULL,
  name      varchar(60) NOT NULL,
  CONSTRAINT product_family_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT product_family_name_not_blank CHECK (length(btrim(name)) > 0)
);

CREATE UNIQUE INDEX product_family_name_uk ON catalog.product_family (tenant_id, lower(name));

ALTER TABLE catalog.product ADD COLUMN family_id uuid;
ALTER TABLE catalog.product ADD CONSTRAINT product_family_fk
  FOREIGN KEY (tenant_id, family_id) REFERENCES catalog.product_family (tenant_id, id);
ALTER TABLE catalog.product_aud ADD COLUMN family_id uuid;
CREATE INDEX product_family_idx ON catalog.product (tenant_id, family_id);

CREATE TABLE catalog.price_list
(
  tenant_id  uuid         NOT NULL,
  id         uuid         NOT NULL,
  name       varchar(100) NOT NULL,
  -- Descuento general sobre el precio del catálogo.
  discount   numeric(7, 4) NOT NULL DEFAULT 0,
  version    bigint       NOT NULL,
  created_at timestamptz  NOT NULL,
  updated_at timestamptz  NOT NULL,
  CONSTRAINT price_list_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT price_list_name_not_blank CHECK (length(btrim(name)) > 0),
  CONSTRAINT price_list_discount CHECK (discount BETWEEN 0 AND 100)
);

CREATE UNIQUE INDEX price_list_name_uk ON catalog.price_list (tenant_id, lower(name));

CREATE TABLE catalog.price_list_rule
(
  tenant_id     uuid     NOT NULL,
  id            uuid     NOT NULL,
  price_list_id uuid     NOT NULL,
  position      smallint NOT NULL,
  product_id    uuid,
  family_id     uuid,
  unit_price    numeric(19, 4),
  discount      numeric(7, 4),
  CONSTRAINT price_list_rule_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT price_list_rule_list_fk FOREIGN KEY (tenant_id, price_list_id)
    REFERENCES catalog.price_list (tenant_id, id) ON DELETE CASCADE,
  CONSTRAINT price_list_rule_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES catalog.product (tenant_id, id),
  CONSTRAINT price_list_rule_family_fk FOREIGN KEY (tenant_id, family_id)
    REFERENCES catalog.product_family (tenant_id, id),
  CONSTRAINT price_list_rule_target CHECK ((product_id IS NULL) <> (family_id IS NULL)),
  CONSTRAINT price_list_rule_value CHECK ((unit_price IS NULL) <> (discount IS NULL)),
  CONSTRAINT price_list_rule_family_discount CHECK (family_id IS NULL OR discount IS NOT NULL),
  CONSTRAINT price_list_rule_unit_price CHECK (unit_price >= 0),
  CONSTRAINT price_list_rule_discount CHECK (discount BETWEEN 0 AND 100)
);

CREATE INDEX price_list_rule_list_idx ON catalog.price_list_rule (tenant_id, price_list_id, position);

CREATE TABLE catalog.price_list_customer
(
  tenant_id     uuid NOT NULL,
  company_id    uuid NOT NULL,
  price_list_id uuid NOT NULL,
  CONSTRAINT price_list_customer_pk PRIMARY KEY (tenant_id, company_id),
  CONSTRAINT price_list_customer_list_fk FOREIGN KEY (tenant_id, price_list_id)
    REFERENCES catalog.price_list (tenant_id, id) ON DELETE CASCADE,
  CONSTRAINT price_list_customer_company_fk FOREIGN KEY (tenant_id, company_id)
    REFERENCES parties.company (tenant_id, id)
);

CREATE INDEX price_list_customer_list_idx ON catalog.price_list_customer (tenant_id, price_list_id);

DO $$
DECLARE
  tbl text;
BEGIN
  FOREACH tbl IN ARRAY ARRAY['catalog.product_family', 'catalog.price_list', 'catalog.price_list_rule',
    'catalog.price_list_customer']
  LOOP
    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', tbl);
    EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', tbl);
    EXECUTE format('CREATE POLICY tenant_isolation ON %s '
                   'USING (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid) '
                   'WITH CHECK (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid)', tbl);
  END LOOP;
END
$$;
