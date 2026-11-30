-- Tipos impositivos y formas de pago (paso 1.12), en Ajustes.
--  * Un tipo impositivo (IVA general, IRPF profesionales) es estable: los productos lo referencian. Su porcentaje cambia
--    con la ley, así que va en tramos de vigencia (tax_rate) y la factura toma el vigente en su fecha.
--  * Una forma de pago tiene uno o varios vencimientos (a tantos días, por un porcentaje del total).
--  * Los datos iniciales los siembra el alta de tenant (TenantSeeder, idempotente). En los tenants que ya existían se
--    siembran al repetir el alta (`just provision-dev` en local): una migración no puede recorrer los tenants, porque
--    la RLS forzada también aplica al dueño de las tablas.

CREATE TABLE shared.tax_type
(
  tenant_id  uuid         NOT NULL,
  id         uuid         NOT NULL,
  kind       varchar(20)  NOT NULL,
  name       varchar(100) NOT NULL,
  is_default boolean      NOT NULL DEFAULT false,
  version    bigint       NOT NULL,
  created_at timestamptz  NOT NULL,
  updated_at timestamptz  NOT NULL,
  CONSTRAINT tax_type_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT tax_type_kind CHECK (kind IN ('vat', 'withholding')),
  CONSTRAINT tax_type_name_not_blank CHECK (length(btrim(name)) > 0)
);

CREATE UNIQUE INDEX tax_type_name_uk ON shared.tax_type (tenant_id, lower(name));
-- Uno por defecto, como mucho, en cada clase.
CREATE UNIQUE INDEX tax_type_default_uk ON shared.tax_type (tenant_id, kind) WHERE is_default;

CREATE TABLE shared.tax_rate
(
  tenant_id             uuid          NOT NULL,
  id                    uuid          NOT NULL,
  tax_type_id           uuid          NOT NULL,
  valid_from            date          NOT NULL,
  rate                  numeric(7, 4) NOT NULL,
  -- Recargo de equivalencia que acompaña a ese IVA; nulo en las retenciones.
  equivalence_surcharge numeric(7, 4),
  CONSTRAINT tax_rate_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT tax_rate_type_fk FOREIGN KEY (tenant_id, tax_type_id)
    REFERENCES shared.tax_type (tenant_id, id) ON DELETE CASCADE,
  CONSTRAINT tax_rate_valid_from_uk UNIQUE (tenant_id, tax_type_id, valid_from),
  CONSTRAINT tax_rate_range CHECK (rate BETWEEN 0 AND 100),
  CONSTRAINT tax_rate_surcharge_range CHECK (equivalence_surcharge IS NULL OR equivalence_surcharge BETWEEN 0 AND 100)
);

CREATE TABLE shared.payment_method
(
  tenant_id  uuid         NOT NULL,
  id         uuid         NOT NULL,
  name       varchar(100) NOT NULL,
  means      varchar(20)  NOT NULL,
  is_default boolean      NOT NULL DEFAULT false,
  version    bigint       NOT NULL,
  created_at timestamptz  NOT NULL,
  updated_at timestamptz  NOT NULL,
  CONSTRAINT payment_method_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT payment_method_means CHECK (means IN ('transfer', 'direct_debit', 'card', 'cash', 'other')),
  CONSTRAINT payment_method_name_not_blank CHECK (length(btrim(name)) > 0)
);

CREATE UNIQUE INDEX payment_method_name_uk ON shared.payment_method (tenant_id, lower(name));
CREATE UNIQUE INDEX payment_method_default_uk ON shared.payment_method (tenant_id) WHERE is_default;

CREATE TABLE shared.payment_installment
(
  tenant_id         uuid         NOT NULL,
  id                uuid         NOT NULL,
  payment_method_id uuid         NOT NULL,
  position          smallint     NOT NULL,
  days              integer      NOT NULL,
  percentage        numeric(5, 2) NOT NULL,
  CONSTRAINT payment_installment_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT payment_installment_method_fk FOREIGN KEY (tenant_id, payment_method_id)
    REFERENCES shared.payment_method (tenant_id, id) ON DELETE CASCADE,
  CONSTRAINT payment_installment_position_uk UNIQUE (tenant_id, payment_method_id, position),
  CONSTRAINT payment_installment_days CHECK (days BETWEEN 0 AND 365),
  CONSTRAINT payment_installment_percentage CHECK (percentage > 0 AND percentage <= 100)
);

-- Forma de pago que se propone en las facturas de una empresa (pendiente desde el paso 1.10).
ALTER TABLE parties.company
  ADD COLUMN payment_method_id uuid,
  ADD CONSTRAINT company_payment_method_fk FOREIGN KEY (tenant_id, payment_method_id)
    REFERENCES shared.payment_method (tenant_id, id);

ALTER TABLE parties.company_aud
  ADD COLUMN payment_method_id uuid;

-- Historial (Envers): mismo patrón que el resto de tablas _aud.
CREATE TABLE shared.tax_type_aud
(
  tenant_id  uuid     NOT NULL,
  id         uuid     NOT NULL,
  rev        bigint   NOT NULL,
  revtype    smallint NOT NULL,
  kind       varchar(20),
  name       varchar(100),
  is_default boolean,
  created_at timestamptz,
  updated_at timestamptz,
  CONSTRAINT tax_type_aud_pk PRIMARY KEY (tenant_id, id, rev),
  CONSTRAINT tax_type_aud_revision_fk FOREIGN KEY (tenant_id, rev) REFERENCES shared.revision (tenant_id, id)
);

CREATE TABLE shared.tax_rate_aud
(
  tenant_id             uuid     NOT NULL,
  id                    uuid     NOT NULL,
  rev                   bigint   NOT NULL,
  revtype               smallint NOT NULL,
  tax_type_id           uuid,
  valid_from            date,
  rate                  numeric(7, 4),
  equivalence_surcharge numeric(7, 4),
  CONSTRAINT tax_rate_aud_pk PRIMARY KEY (tenant_id, id, rev),
  CONSTRAINT tax_rate_aud_revision_fk FOREIGN KEY (tenant_id, rev) REFERENCES shared.revision (tenant_id, id)
);

CREATE TABLE shared.payment_method_aud
(
  tenant_id  uuid     NOT NULL,
  id         uuid     NOT NULL,
  rev        bigint   NOT NULL,
  revtype    smallint NOT NULL,
  name       varchar(100),
  means      varchar(20),
  is_default boolean,
  created_at timestamptz,
  updated_at timestamptz,
  CONSTRAINT payment_method_aud_pk PRIMARY KEY (tenant_id, id, rev),
  CONSTRAINT payment_method_aud_revision_fk FOREIGN KEY (tenant_id, rev) REFERENCES shared.revision (tenant_id, id)
);

CREATE TABLE shared.payment_installment_aud
(
  tenant_id         uuid     NOT NULL,
  id                uuid     NOT NULL,
  rev               bigint   NOT NULL,
  revtype           smallint NOT NULL,
  payment_method_id uuid,
  position          smallint,
  days              integer,
  percentage        numeric(5, 2),
  CONSTRAINT payment_installment_aud_pk PRIMARY KEY (tenant_id, id, rev),
  CONSTRAINT payment_installment_aud_revision_fk FOREIGN KEY (tenant_id, rev) REFERENCES shared.revision (tenant_id, id)
);

DO $$
DECLARE
  tbl text;
BEGIN
  FOREACH tbl IN ARRAY ARRAY['shared.tax_type', 'shared.tax_rate', 'shared.payment_method', 'shared.payment_installment',
    'shared.tax_type_aud', 'shared.tax_rate_aud', 'shared.payment_method_aud', 'shared.payment_installment_aud']
  LOOP
    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', tbl);
    EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', tbl);
    EXECUTE format('CREATE POLICY tenant_isolation ON %s '
                   'USING (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid) '
                   'WITH CHECK (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid)', tbl);
  END LOOP;
END
$$;
