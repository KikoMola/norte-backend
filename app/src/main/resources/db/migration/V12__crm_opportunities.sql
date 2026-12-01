-- Oportunidades y embudo (paso 2.5).
--  * shared.tenant_user: los usuarios que han entrado alguna vez, para elegir responsable sin llamar a Keycloak. Se
--    apunta (o se refresca su nombre) en cada GET /me.
--  * crm.opportunity_stage: etapas configurables por tenant, en orden. Se siembran en el alta de tenant. La posición
--    es única, pero se comprueba al final de la transacción: reordenar intercambia posiciones.
--  * crm.opportunity: abierta en una etapa, o cerrada (ganada o perdida) recordando la etapa en que se cerró.

CREATE TABLE shared.tenant_user
(
  tenant_id    uuid         NOT NULL,
  id           varchar(64)  NOT NULL,
  username     varchar(255) NOT NULL,
  name         varchar(255) NOT NULL,
  email        varchar(255),
  last_seen_at timestamptz  NOT NULL,
  CONSTRAINT tenant_user_pk PRIMARY KEY (tenant_id, id)
);

CREATE TABLE crm.opportunity_stage
(
  tenant_id   uuid        NOT NULL,
  id          uuid        NOT NULL,
  name        varchar(60) NOT NULL,
  probability integer     NOT NULL,
  position    integer     NOT NULL,
  CONSTRAINT opportunity_stage_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT opportunity_stage_position_uk UNIQUE (tenant_id, position) DEFERRABLE INITIALLY DEFERRED,
  CONSTRAINT opportunity_stage_name_not_blank CHECK (length(btrim(name)) > 0),
  CONSTRAINT opportunity_stage_probability CHECK (probability BETWEEN 0 AND 100)
);

CREATE TABLE crm.opportunity
(
  tenant_id           uuid           NOT NULL,
  id                  uuid           NOT NULL,
  title               varchar(200)   NOT NULL,
  company_id          uuid           NOT NULL,
  contact_id          uuid,
  -- En euros, sin impuestos.
  amount              numeric(19, 4) NOT NULL,
  probability         integer        NOT NULL,
  expected_close_date date           NOT NULL,
  owner_id            varchar(64)    NOT NULL,
  stage_id            uuid           NOT NULL,
  status              varchar(10)    NOT NULL,
  closed_at           timestamptz,
  loss_reason         varchar(20),
  close_note          varchar(1000),
  description         varchar(2000),
  version             bigint         NOT NULL,
  created_at          timestamptz    NOT NULL,
  updated_at          timestamptz    NOT NULL,
  CONSTRAINT opportunity_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT opportunity_company_fk FOREIGN KEY (tenant_id, company_id) REFERENCES parties.company (tenant_id, id),
  CONSTRAINT opportunity_contact_fk FOREIGN KEY (tenant_id, contact_id) REFERENCES parties.contact (tenant_id, id),
  CONSTRAINT opportunity_stage_fk FOREIGN KEY (tenant_id, stage_id) REFERENCES crm.opportunity_stage (tenant_id, id),
  CONSTRAINT opportunity_title_not_blank CHECK (length(btrim(title)) > 0),
  CONSTRAINT opportunity_amount_positive CHECK (amount >= 0),
  CONSTRAINT opportunity_probability CHECK (probability BETWEEN 0 AND 100),
  CONSTRAINT opportunity_status CHECK (status IN ('open', 'won', 'lost')),
  CONSTRAINT opportunity_closed CHECK ((status = 'open') = (closed_at IS NULL)),
  CONSTRAINT opportunity_loss_reason CHECK ((status = 'lost') = (loss_reason IS NOT NULL)),
  CONSTRAINT opportunity_loss_reason_code CHECK (loss_reason IN ('price', 'competitor', 'timing', 'no_budget',
                                                                 'no_decision', 'no_response', 'other'))
);

-- Embudo y listados: abiertas por etapa y cierre previsto (con el id para el cursor); por empresa y responsable.
CREATE INDEX opportunity_status_close_idx ON crm.opportunity (tenant_id, status, expected_close_date, id);
CREATE INDEX opportunity_stage_idx ON crm.opportunity (tenant_id, stage_id, status);
CREATE INDEX opportunity_company_idx ON crm.opportunity (tenant_id, company_id);
CREATE INDEX opportunity_closed_idx ON crm.opportunity (tenant_id, status, closed_at);
CREATE INDEX opportunity_title_trgm_idx ON crm.opportunity USING gin (tenant_id, lower(title) gin_trgm_ops);

CREATE TABLE crm.opportunity_aud
(
  tenant_id           uuid     NOT NULL,
  id                  uuid     NOT NULL,
  rev                 bigint   NOT NULL,
  revtype             smallint NOT NULL,
  title               varchar(200),
  company_id          uuid,
  contact_id          uuid,
  amount              numeric(19, 4),
  probability         integer,
  expected_close_date date,
  owner_id            varchar(64),
  stage_id            uuid,
  status              varchar(10),
  closed_at           timestamptz,
  loss_reason         varchar(20),
  close_note          varchar(1000),
  description         varchar(2000),
  created_at          timestamptz,
  updated_at          timestamptz,
  CONSTRAINT opportunity_aud_pk PRIMARY KEY (tenant_id, id, rev),
  CONSTRAINT opportunity_aud_revision_fk FOREIGN KEY (tenant_id, rev) REFERENCES shared.revision (tenant_id, id)
);

CREATE INDEX opportunity_aud_history_idx ON crm.opportunity_aud (tenant_id, id, rev DESC);

DO $$
DECLARE
  tbl text;
BEGIN
  FOREACH tbl IN ARRAY ARRAY['shared.tenant_user', 'crm.opportunity_stage', 'crm.opportunity', 'crm.opportunity_aud']
  LOOP
    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', tbl);
    EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', tbl);
    EXECUTE format('CREATE POLICY tenant_isolation ON %s '
                   'USING (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid) '
                   'WITH CHECK (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid)', tbl);
  END LOOP;
END
$$;
