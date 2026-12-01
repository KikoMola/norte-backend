-- Facturación (pasos 1.13 a 1.17). El modelo está preparado para la normativa desde el principio (ADR 0008 y 0010):
--  * Una factura emitida es inmutable: los triggers de abajo rechazan cambiar sus datos fiscales, sus líneas, su
--    desglose o sus vencimientos. Se corrige con una rectificativa (rectifies_id).
--  * Al emitir se guardan como datos los porcentajes de cada línea, el desglose por tipo, los vencimientos y una copia
--    del cliente: no se recalculan nunca.
--  * Cada factura tiene un registro de eventos (alta, emisión, envío, cobros) y sitio para la huella y el estado de
--    envío a la AEAT (hito 6).
--  * La numeración es un contador por serie y ejercicio con bloqueo de fila, nunca una secuencia.

CREATE TABLE invoicing.invoice_series
(
  tenant_id    uuid        NOT NULL,
  id           uuid        NOT NULL,
  code         varchar(10) NOT NULL,
  name         varchar(100) NOT NULL,
  -- Serie de rectificativas: las facturas que corrigen a otra van numeradas aparte.
  is_rectifying boolean    NOT NULL DEFAULT false,
  is_default   boolean     NOT NULL DEFAULT false,
  version      bigint      NOT NULL,
  created_at   timestamptz NOT NULL,
  updated_at   timestamptz NOT NULL,
  CONSTRAINT invoice_series_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT invoice_series_code_uk UNIQUE (tenant_id, code),
  CONSTRAINT invoice_series_code_format CHECK (code ~ '^[A-Z0-9]{1,10}$')
);

-- Una serie por defecto para las facturas normales y otra para las rectificativas.
CREATE UNIQUE INDEX invoice_series_default_uk ON invoicing.invoice_series (tenant_id, is_rectifying) WHERE is_default;

CREATE TABLE invoicing.invoice_counter
(
  tenant_id   uuid    NOT NULL,
  series_id   uuid    NOT NULL,
  fiscal_year integer NOT NULL,
  last_number integer NOT NULL,
  CONSTRAINT invoice_counter_pk PRIMARY KEY (tenant_id, series_id, fiscal_year),
  CONSTRAINT invoice_counter_series_fk FOREIGN KEY (tenant_id, series_id) REFERENCES invoicing.invoice_series (tenant_id, id),
  CONSTRAINT invoice_counter_positive CHECK (last_number > 0)
);

-- Último eslabón de la cadena de huellas del tenant; se lee con bloqueo de fila al emitir.
CREATE TABLE invoicing.invoice_chain
(
  tenant_id  uuid NOT NULL,
  last_hash  char(64),
  CONSTRAINT invoice_chain_pk PRIMARY KEY (tenant_id)
);

CREATE TABLE invoicing.invoice
(
  tenant_id               uuid           NOT NULL,
  id                      uuid           NOT NULL,
  status                  varchar(10)    NOT NULL,
  series_id               uuid           NOT NULL,
  -- Número: solo al emitir.
  fiscal_year             integer,
  number                  integer,
  full_number             varchar(30),
  issue_date              date           NOT NULL,
  customer_id             uuid           NOT NULL,
  -- Copia del cliente al emitir: si después cambia su ficha, la factura no.
  customer_name           varchar(200),
  customer_tax_id         varchar(15),
  customer_address_line1  varchar(200),
  customer_address_line2  varchar(200),
  customer_postal_code    varchar(20),
  customer_city           varchar(100),
  customer_province       varchar(100),
  customer_country        char(2),
  customer_email          varchar(254),
  payment_method_id       uuid,
  payment_method_name     varchar(100),
  withholding_tax_type_id uuid,
  equivalence_surcharge   boolean        NOT NULL DEFAULT false,
  notes                   varchar(1000),
  -- Totales en euros; en un borrador son una vista previa, al emitir se congelan.
  base_total              numeric(19, 2) NOT NULL DEFAULT 0,
  vat_total               numeric(19, 2) NOT NULL DEFAULT 0,
  surcharge_total         numeric(19, 2) NOT NULL DEFAULT 0,
  withholding_total       numeric(19, 2) NOT NULL DEFAULT 0,
  total                   numeric(19, 2) NOT NULL DEFAULT 0,
  paid_total              numeric(19, 2) NOT NULL DEFAULT 0,
  rectifies_id            uuid,
  -- Huella encadenada (ADR 0010) y estado de envío a la AEAT (hito 6).
  hash                    char(64),
  previous_hash           char(64),
  submission_status       varchar(20),
  pdf_path                varchar(512),
  issued_at               timestamptz,
  sent_at                 timestamptz,
  version                 bigint         NOT NULL,
  created_at              timestamptz    NOT NULL,
  updated_at              timestamptz    NOT NULL,
  CONSTRAINT invoice_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT invoice_series_fk FOREIGN KEY (tenant_id, series_id) REFERENCES invoicing.invoice_series (tenant_id, id),
  CONSTRAINT invoice_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES parties.company (tenant_id, id),
  CONSTRAINT invoice_rectifies_fk FOREIGN KEY (tenant_id, rectifies_id) REFERENCES invoicing.invoice (tenant_id, id),
  CONSTRAINT invoice_number_uk UNIQUE (tenant_id, series_id, fiscal_year, number),
  CONSTRAINT invoice_full_number_uk UNIQUE (tenant_id, full_number),
  CONSTRAINT invoice_status CHECK (status IN ('draft', 'issued')),
  CONSTRAINT invoice_issued_has_number CHECK (
    status = 'draft' OR (number IS NOT NULL AND fiscal_year IS NOT NULL AND full_number IS NOT NULL
                         AND customer_name IS NOT NULL AND customer_tax_id IS NOT NULL AND hash IS NOT NULL
                         AND issued_at IS NOT NULL)),
  CONSTRAINT invoice_draft_has_no_number CHECK (status = 'issued' OR (number IS NULL AND full_number IS NULL)),
  CONSTRAINT invoice_paid_range CHECK (paid_total >= 0)
);

CREATE INDEX invoice_list_idx ON invoicing.invoice (tenant_id, status, issue_date DESC, id DESC);
CREATE INDEX invoice_customer_idx ON invoicing.invoice (tenant_id, customer_id);

CREATE TABLE invoicing.invoice_line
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
  discount       numeric(7, 4)  NOT NULL DEFAULT 0,
  tax_type_id    uuid           NOT NULL,
  -- Porcentajes aplicados: en un borrador, los vigentes en su fecha; al emitir, congelados.
  vat_rate       numeric(7, 4)  NOT NULL,
  surcharge_rate numeric(7, 4)  NOT NULL DEFAULT 0,
  base           numeric(19, 2) NOT NULL,
  CONSTRAINT invoice_line_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT invoice_line_invoice_fk FOREIGN KEY (tenant_id, invoice_id)
    REFERENCES invoicing.invoice (tenant_id, id) ON DELETE CASCADE,
  CONSTRAINT invoice_line_quantity CHECK (quantity <> 0),
  CONSTRAINT invoice_line_discount CHECK (discount BETWEEN 0 AND 100)
);

CREATE INDEX invoice_line_invoice_idx ON invoicing.invoice_line (tenant_id, invoice_id, position);

-- Desglose por tipo (IVA, recargo y retención), guardado al emitir.
CREATE TABLE invoicing.invoice_tax
(
  tenant_id  uuid           NOT NULL,
  id         uuid           NOT NULL,
  invoice_id uuid           NOT NULL,
  kind       varchar(20)    NOT NULL,
  rate       numeric(7, 4)  NOT NULL,
  base       numeric(19, 2) NOT NULL,
  amount     numeric(19, 2) NOT NULL,
  CONSTRAINT invoice_tax_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT invoice_tax_invoice_fk FOREIGN KEY (tenant_id, invoice_id)
    REFERENCES invoicing.invoice (tenant_id, id) ON DELETE CASCADE,
  CONSTRAINT invoice_tax_kind CHECK (kind IN ('vat', 'surcharge', 'withholding'))
);

-- Vencimientos, calculados al emitir con la forma de pago.
CREATE TABLE invoicing.invoice_due
(
  tenant_id  uuid           NOT NULL,
  id         uuid           NOT NULL,
  invoice_id uuid           NOT NULL,
  position   smallint       NOT NULL,
  due_date   date           NOT NULL,
  amount     numeric(19, 2) NOT NULL,
  CONSTRAINT invoice_due_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT invoice_due_invoice_fk FOREIGN KEY (tenant_id, invoice_id)
    REFERENCES invoicing.invoice (tenant_id, id) ON DELETE CASCADE
);

-- Cobros manuales (paso 1.17); la tesorería completa llega en el hito 4.
CREATE TABLE invoicing.invoice_payment
(
  tenant_id         uuid           NOT NULL,
  id                uuid           NOT NULL,
  invoice_id        uuid           NOT NULL,
  paid_on           date           NOT NULL,
  amount            numeric(19, 2) NOT NULL,
  payment_method_id uuid,
  note              varchar(200),
  created_at        timestamptz    NOT NULL,
  CONSTRAINT invoice_payment_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT invoice_payment_invoice_fk FOREIGN KEY (tenant_id, invoice_id) REFERENCES invoicing.invoice (tenant_id, id),
  CONSTRAINT invoice_payment_amount CHECK (amount > 0)
);

CREATE INDEX invoice_payment_invoice_idx ON invoicing.invoice_payment (tenant_id, invoice_id, paid_on);

-- Registro de eventos de cada factura: quién hizo qué y cuándo.
CREATE TABLE invoicing.invoice_event
(
  tenant_id   uuid         NOT NULL,
  id          uuid         NOT NULL,
  invoice_id  uuid         NOT NULL,
  kind        varchar(20)  NOT NULL,
  occurred_at timestamptz  NOT NULL,
  user_id     varchar(64),
  user_name   varchar(255),
  detail      varchar(500),
  CONSTRAINT invoice_event_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT invoice_event_invoice_fk FOREIGN KEY (tenant_id, invoice_id)
    REFERENCES invoicing.invoice (tenant_id, id) ON DELETE CASCADE,
  CONSTRAINT invoice_event_kind CHECK (kind IN ('created', 'updated', 'issued', 'sent', 'payment', 'payment_removed'))
);

CREATE INDEX invoice_event_invoice_idx ON invoicing.invoice_event (tenant_id, invoice_id, occurred_at);

-- Inmutabilidad de lo emitido. Solo pueden cambiar el cobro, el envío, el PDF, el estado de envío a la AEAT y la versión.
CREATE FUNCTION invoicing.protect_issued_invoice() RETURNS trigger
  LANGUAGE plpgsql AS
$$
BEGIN
  IF TG_OP = 'DELETE' THEN
    IF OLD.status = 'issued' THEN
      RAISE EXCEPTION 'Una factura emitida no se puede borrar (%)', OLD.full_number USING ERRCODE = 'check_violation';
    END IF;
    RETURN OLD;
  END IF;
  IF OLD.status = 'issued' AND (
       NEW.status, NEW.series_id, NEW.fiscal_year, NEW.number, NEW.full_number, NEW.issue_date, NEW.customer_id,
       NEW.customer_name, NEW.customer_tax_id, NEW.customer_address_line1, NEW.customer_address_line2,
       NEW.customer_postal_code, NEW.customer_city, NEW.customer_province, NEW.customer_country,
       NEW.payment_method_id, NEW.withholding_tax_type_id, NEW.equivalence_surcharge, NEW.notes, NEW.base_total,
       NEW.vat_total, NEW.surcharge_total, NEW.withholding_total, NEW.total, NEW.rectifies_id, NEW.hash,
       NEW.previous_hash, NEW.issued_at)
     IS DISTINCT FROM (
       OLD.status, OLD.series_id, OLD.fiscal_year, OLD.number, OLD.full_number, OLD.issue_date, OLD.customer_id,
       OLD.customer_name, OLD.customer_tax_id, OLD.customer_address_line1, OLD.customer_address_line2,
       OLD.customer_postal_code, OLD.customer_city, OLD.customer_province, OLD.customer_country,
       OLD.payment_method_id, OLD.withholding_tax_type_id, OLD.equivalence_surcharge, OLD.notes, OLD.base_total,
       OLD.vat_total, OLD.surcharge_total, OLD.withholding_total, OLD.total, OLD.rectifies_id, OLD.hash,
       OLD.previous_hash, OLD.issued_at) THEN
    RAISE EXCEPTION 'Una factura emitida no se puede modificar (%)', OLD.full_number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER invoice_immutable
  BEFORE UPDATE OR DELETE ON invoicing.invoice
  FOR EACH ROW EXECUTE FUNCTION invoicing.protect_issued_invoice();

-- Líneas, desglose y vencimientos de una factura emitida tampoco cambian.
CREATE FUNCTION invoicing.protect_issued_children() RETURNS trigger
  LANGUAGE plpgsql AS
$$
DECLARE
  parent uuid := COALESCE(NEW.invoice_id, OLD.invoice_id);
  tenant uuid := COALESCE(NEW.tenant_id, OLD.tenant_id);
BEGIN
  IF EXISTS (SELECT 1 FROM invoicing.invoice WHERE tenant_id = tenant AND id = parent AND status = 'issued') THEN
    RAISE EXCEPTION 'Los datos de una factura emitida no se pueden modificar' USING ERRCODE = 'check_violation';
  END IF;
  RETURN COALESCE(NEW, OLD);
END
$$;

CREATE TRIGGER invoice_line_immutable
  BEFORE INSERT OR UPDATE OR DELETE ON invoicing.invoice_line
  FOR EACH ROW EXECUTE FUNCTION invoicing.protect_issued_children();
CREATE TRIGGER invoice_tax_immutable
  BEFORE INSERT OR UPDATE OR DELETE ON invoicing.invoice_tax
  FOR EACH ROW EXECUTE FUNCTION invoicing.protect_issued_children();
CREATE TRIGGER invoice_due_immutable
  BEFORE INSERT OR UPDATE OR DELETE ON invoicing.invoice_due
  FOR EACH ROW EXECUTE FUNCTION invoicing.protect_issued_children();

DO $$
DECLARE
  tbl text;
BEGIN
  FOREACH tbl IN ARRAY ARRAY['invoicing.invoice_series', 'invoicing.invoice_counter', 'invoicing.invoice_chain',
    'invoicing.invoice', 'invoicing.invoice_line', 'invoicing.invoice_tax', 'invoicing.invoice_due',
    'invoicing.invoice_payment', 'invoicing.invoice_event']
  LOOP
    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', tbl);
    EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', tbl);
    EXECUTE format('CREATE POLICY tenant_isolation ON %s '
                   'USING (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid) '
                   'WITH CHECK (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid)', tbl);
  END LOOP;
END
$$;
