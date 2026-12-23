-- Contabilidad (hito 5): plan contable, asientos y cierres. Un asiento no se cambia ni se borra: se anula con otro.

CREATE TABLE accounting.account
(
  tenant_id  uuid         NOT NULL,
  id         uuid         NOT NULL,
  code       varchar(10)  NOT NULL,
  name       varchar(150) NOT NULL,
  archived   boolean      NOT NULL DEFAULT false,
  version    bigint       NOT NULL,
  created_at timestamptz  NOT NULL,
  updated_at timestamptz  NOT NULL,
  CONSTRAINT account_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT account_code_uk UNIQUE (tenant_id, code),
  CONSTRAINT account_code CHECK (code ~ '^[1-7][0-9]{2,9}$')
);

CREATE TABLE accounting.journal_entry
(
  tenant_id     uuid         NOT NULL,
  id            uuid         NOT NULL,
  number        varchar(20)  NOT NULL,
  fiscal_year   integer      NOT NULL,
  issue_date    date         NOT NULL,
  kind          varchar(15)  NOT NULL,
  description   varchar(200) NOT NULL,
  -- Los automáticos, de qué factura salen y, si son de un cobro o un pago, de cuál.
  source_kind   varchar(20),
  source_id     uuid,
  settlement_id uuid,
  reverses_id   uuid,
  created_at    timestamptz  NOT NULL,
  CONSTRAINT journal_entry_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT journal_entry_number_uk UNIQUE (tenant_id, number),
  CONSTRAINT journal_entry_reverses_uk UNIQUE (tenant_id, reverses_id),
  CONSTRAINT journal_entry_kind CHECK
    (kind IN ('manual', 'automatic', 'reversal', 'regularization', 'closing', 'opening')),
  CONSTRAINT journal_entry_source CHECK ((kind <> 'automatic' OR source_id IS NOT NULL)
    AND (source_kind IS NULL) = (source_id IS NULL)),
  CONSTRAINT journal_entry_reversal CHECK ((kind = 'reversal') = (reverses_id IS NOT NULL)),
  CONSTRAINT journal_entry_reverses_fk FOREIGN KEY (tenant_id, reverses_id)
    REFERENCES accounting.journal_entry (tenant_id, id)
);

-- Una factura, un cobro o un pago se contabilizan una sola vez.
CREATE UNIQUE INDEX journal_entry_source_uk ON accounting.journal_entry
  (tenant_id, source_kind, source_id, COALESCE(settlement_id, source_id)) WHERE kind = 'automatic';
CREATE INDEX journal_entry_date_idx ON accounting.journal_entry (tenant_id, issue_date DESC, created_at DESC, id DESC);

CREATE TABLE accounting.journal_entry_line
(
  tenant_id  uuid           NOT NULL,
  id         uuid           NOT NULL,
  entry_id   uuid           NOT NULL,
  position   smallint       NOT NULL,
  account_id uuid           NOT NULL,
  debit      numeric(19, 2) NOT NULL,
  credit     numeric(19, 2) NOT NULL,
  CONSTRAINT journal_entry_line_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT journal_entry_line_uk UNIQUE (tenant_id, entry_id, position),
  CONSTRAINT journal_entry_line_side CHECK (debit >= 0 AND credit >= 0 AND (debit = 0) <> (credit = 0)),
  CONSTRAINT journal_entry_line_entry_fk FOREIGN KEY (tenant_id, entry_id)
    REFERENCES accounting.journal_entry (tenant_id, id),
  CONSTRAINT journal_entry_line_account_fk FOREIGN KEY (tenant_id, account_id)
    REFERENCES accounting.account (tenant_id, id)
);

CREATE INDEX journal_entry_line_account_idx ON accounting.journal_entry_line (tenant_id, account_id);

-- Hasta qué día no se admiten asientos. Contabilizar bloquea esta fila, así no se cuela nada mientras se cierra.
CREATE TABLE accounting.ledger_lock
(
  tenant_id    uuid NOT NULL,
  locked_until date,
  CONSTRAINT ledger_lock_pk PRIMARY KEY (tenant_id)
);

CREATE TABLE accounting.fiscal_year_close
(
  tenant_id   uuid        NOT NULL,
  fiscal_year integer     NOT NULL,
  closed_at   timestamptz NOT NULL,
  CONSTRAINT fiscal_year_close_pk PRIMARY KEY (tenant_id, fiscal_year)
);

DO $$
DECLARE
  tbl text;
BEGIN
  FOREACH tbl IN ARRAY ARRAY['account', 'journal_entry', 'journal_entry_line', 'ledger_lock', 'fiscal_year_close']
  LOOP
    EXECUTE format('ALTER TABLE accounting.%I ENABLE ROW LEVEL SECURITY', tbl);
    EXECUTE format('ALTER TABLE accounting.%I FORCE ROW LEVEL SECURITY', tbl);
    EXECUTE format('CREATE POLICY tenant_isolation ON accounting.%I '
                   'USING (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid) '
                   'WITH CHECK (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid)', tbl);
  END LOOP;
END
$$;
