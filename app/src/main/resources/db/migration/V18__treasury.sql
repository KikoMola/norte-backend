-- Tesorería (pasos 4.3 a 4.5): cuentas bancarias, vencimientos, mandatos, remesas y conciliación.
--  * due_item es una copia de los vencimientos de las facturas, para listarlos juntos. Lo que se ha cobrado o pagado lo
--    sabe la factura; esta tabla se rehace a partir de ella con cada evento.

CREATE TABLE treasury.bank_account
(
  tenant_id       uuid           NOT NULL,
  id              uuid           NOT NULL,
  name            varchar(100)   NOT NULL,
  iban            varchar(34)    NOT NULL,
  bic             varchar(11),
  creditor_id     varchar(35),
  opening_balance numeric(19, 2) NOT NULL,
  opening_date    date           NOT NULL,
  archived        boolean        NOT NULL DEFAULT false,
  version         bigint         NOT NULL,
  created_at      timestamptz    NOT NULL,
  updated_at      timestamptz    NOT NULL,
  CONSTRAINT bank_account_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT bank_account_iban_uk UNIQUE (tenant_id, iban)
);

CREATE TABLE treasury.due_item
(
  tenant_id       uuid           NOT NULL,
  id              uuid           NOT NULL,
  direction       varchar(10)    NOT NULL,
  -- Factura emitida o de proveedor, según el sentido, y cuál de sus vencimientos es.
  source_id       uuid           NOT NULL,
  position        smallint       NOT NULL,
  document_number varchar(60)    NOT NULL,
  party_id        uuid           NOT NULL,
  party_name      varchar(200)   NOT NULL,
  due_date        date           NOT NULL,
  amount          numeric(19, 2) NOT NULL,
  settled         numeric(19, 2) NOT NULL,
  means           varchar(20)    NOT NULL,
  created_at      timestamptz    NOT NULL,
  CONSTRAINT due_item_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT due_item_source_uk UNIQUE (tenant_id, direction, source_id, position),
  CONSTRAINT due_item_direction CHECK (direction IN ('receivable', 'payable')),
  CONSTRAINT due_item_settled CHECK (settled BETWEEN 0 AND amount)
);

CREATE TABLE treasury.direct_debit_mandate
(
  tenant_id  uuid         NOT NULL,
  id         uuid         NOT NULL,
  company_id uuid         NOT NULL,
  reference  varchar(35)  NOT NULL,
  iban       varchar(34)  NOT NULL,
  signed_on  date         NOT NULL,
  active     boolean      NOT NULL DEFAULT true,
  created_at timestamptz  NOT NULL,
  CONSTRAINT direct_debit_mandate_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT direct_debit_mandate_reference_uk UNIQUE (tenant_id, reference),
  CONSTRAINT direct_debit_mandate_company_fk FOREIGN KEY (tenant_id, company_id) REFERENCES parties.company (tenant_id, id)
);

CREATE UNIQUE INDEX direct_debit_mandate_active_uk ON treasury.direct_debit_mandate (tenant_id, company_id) WHERE active;

CREATE TABLE treasury.direct_debit_batch
(
  tenant_id       uuid        NOT NULL,
  id              uuid        NOT NULL,
  number          varchar(20) NOT NULL,
  status          varchar(10) NOT NULL,
  bank_account_id uuid        NOT NULL,
  issue_date      date        NOT NULL,
  charge_date     date        NOT NULL,
  version         bigint      NOT NULL,
  created_at      timestamptz NOT NULL,
  CONSTRAINT direct_debit_batch_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT direct_debit_batch_number_uk UNIQUE (tenant_id, number),
  CONSTRAINT direct_debit_batch_status CHECK (status IN ('open', 'settled')),
  CONSTRAINT direct_debit_batch_account_fk FOREIGN KEY (tenant_id, bank_account_id)
    REFERENCES treasury.bank_account (tenant_id, id)
);

CREATE TABLE treasury.direct_debit_batch_item
(
  tenant_id     uuid           NOT NULL,
  id            uuid           NOT NULL,
  batch_id      uuid           NOT NULL,
  position      smallint       NOT NULL,
  due_item_id   uuid           NOT NULL,
  mandate_id    uuid           NOT NULL,
  amount        numeric(19, 2) NOT NULL,
  -- El cobro que se registró al cobrar la remesa.
  settlement_id uuid,
  returned      boolean        NOT NULL DEFAULT false,
  CONSTRAINT direct_debit_batch_item_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT direct_debit_batch_item_uk UNIQUE (tenant_id, batch_id, due_item_id),
  CONSTRAINT direct_debit_batch_item_batch_fk FOREIGN KEY (tenant_id, batch_id)
    REFERENCES treasury.direct_debit_batch (tenant_id, id) ON DELETE CASCADE,
  CONSTRAINT direct_debit_batch_item_due_fk FOREIGN KEY (tenant_id, due_item_id) REFERENCES treasury.due_item (tenant_id, id),
  CONSTRAINT direct_debit_batch_item_mandate_fk FOREIGN KEY (tenant_id, mandate_id)
    REFERENCES treasury.direct_debit_mandate (tenant_id, id)
);

CREATE TABLE treasury.bank_transaction
(
  tenant_id       uuid           NOT NULL,
  id              uuid           NOT NULL,
  bank_account_id uuid           NOT NULL,
  issue_date      date           NOT NULL,
  value_date      date           NOT NULL,
  amount          numeric(19, 2) NOT NULL,
  concept         varchar(1000)  NOT NULL,
  -- Resumen de sus datos: importar dos veces el mismo extracto no repite movimientos.
  fingerprint     varchar(80)    NOT NULL,
  status          varchar(10)    NOT NULL,
  note            varchar(200),
  version         bigint         NOT NULL,
  created_at      timestamptz    NOT NULL,
  CONSTRAINT bank_transaction_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT bank_transaction_fingerprint_uk UNIQUE (tenant_id, bank_account_id, fingerprint),
  CONSTRAINT bank_transaction_status CHECK (status IN ('pending', 'reconciled', 'dismissed')),
  CONSTRAINT bank_transaction_account_fk FOREIGN KEY (tenant_id, bank_account_id)
    REFERENCES treasury.bank_account (tenant_id, id)
);

CREATE TABLE treasury.bank_transaction_match
(
  tenant_id       uuid           NOT NULL,
  id              uuid           NOT NULL,
  transaction_id  uuid           NOT NULL,
  position        smallint       NOT NULL,
  direction       varchar(10)    NOT NULL,
  amount          numeric(19, 2) NOT NULL,
  -- Un cobro o pago de una factura…
  source_id       uuid,
  document_number varchar(60)    NOT NULL,
  settlement_id   uuid,
  -- … o una remesa entera; settled_batch dice si se cobró al conciliar.
  batch_id        uuid,
  settled_batch   boolean        NOT NULL DEFAULT false,
  CONSTRAINT bank_transaction_match_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT bank_transaction_match_target CHECK ((source_id IS NULL) <> (batch_id IS NULL)),
  CONSTRAINT bank_transaction_match_transaction_fk FOREIGN KEY (tenant_id, transaction_id)
    REFERENCES treasury.bank_transaction (tenant_id, id) ON DELETE CASCADE
);

CREATE INDEX due_item_open_idx ON treasury.due_item (tenant_id, due_date, created_at, id) WHERE settled < amount;
CREATE INDEX due_item_date_idx ON treasury.due_item (tenant_id, due_date, created_at, id);
CREATE INDEX direct_debit_batch_date_idx ON treasury.direct_debit_batch (tenant_id, issue_date DESC, created_at DESC, id DESC);
CREATE INDEX direct_debit_batch_item_due_idx ON treasury.direct_debit_batch_item (tenant_id, due_item_id);
CREATE INDEX bank_transaction_date_idx
  ON treasury.bank_transaction (tenant_id, bank_account_id, issue_date DESC, created_at DESC, id DESC);
CREATE INDEX bank_transaction_match_transaction_idx ON treasury.bank_transaction_match (tenant_id, transaction_id);

DO $$
DECLARE
  tbl text;
BEGIN
  FOREACH tbl IN ARRAY ARRAY['bank_account', 'due_item', 'direct_debit_mandate', 'direct_debit_batch',
    'direct_debit_batch_item', 'bank_transaction', 'bank_transaction_match']
  LOOP
    EXECUTE format('ALTER TABLE treasury.%I ENABLE ROW LEVEL SECURITY', tbl);
    EXECUTE format('ALTER TABLE treasury.%I FORCE ROW LEVEL SECURITY', tbl);
    EXECUTE format('CREATE POLICY tenant_isolation ON treasury.%I '
                   'USING (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid) '
                   'WITH CHECK (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid)', tbl);
  END LOOP;
END
$$;
