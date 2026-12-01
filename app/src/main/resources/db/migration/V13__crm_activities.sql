-- Actividades del CRM (paso 2.7): llamadas, reuniones, tareas y emails ligados a una empresa, un contacto o una
-- oportunidad, con su responsable, cuándo son y un recordatorio opcional por correo.
--  * reminder_job_id es el trabajo de JobRunr que enviará el recordatorio; se cancela y se vuelve a programar al
--    cambiar la actividad. reminder_sent_at evita mandarlo dos veces.
--  * Sin historial (Envers): una actividad es en sí misma un apunte del historial comercial.

CREATE TABLE crm.activity
(
  tenant_id        uuid         NOT NULL,
  id               uuid         NOT NULL,
  kind             varchar(10)  NOT NULL,
  subject          varchar(200) NOT NULL,
  notes            varchar(4000),
  due_at           timestamptz  NOT NULL,
  remind_at        timestamptz,
  reminder_job_id  uuid,
  reminder_sent_at timestamptz,
  owner_id         varchar(64)  NOT NULL,
  company_id       uuid,
  contact_id       uuid,
  opportunity_id   uuid,
  done             boolean      NOT NULL DEFAULT false,
  done_at          timestamptz,
  version          bigint       NOT NULL,
  created_at       timestamptz  NOT NULL,
  updated_at       timestamptz  NOT NULL,
  CONSTRAINT activity_pk PRIMARY KEY (tenant_id, id),
  CONSTRAINT activity_company_fk FOREIGN KEY (tenant_id, company_id) REFERENCES parties.company (tenant_id, id),
  CONSTRAINT activity_contact_fk FOREIGN KEY (tenant_id, contact_id) REFERENCES parties.contact (tenant_id, id),
  CONSTRAINT activity_opportunity_fk FOREIGN KEY (tenant_id, opportunity_id)
    REFERENCES crm.opportunity (tenant_id, id) ON DELETE SET NULL (opportunity_id),
  CONSTRAINT activity_kind CHECK (kind IN ('call', 'meeting', 'task', 'email')),
  CONSTRAINT activity_subject_not_blank CHECK (length(btrim(subject)) > 0),
  CONSTRAINT activity_linked CHECK (company_id IS NOT NULL OR contact_id IS NOT NULL OR opportunity_id IS NOT NULL),
  CONSTRAINT activity_done CHECK (done = (done_at IS NOT NULL))
);

-- Agenda y «Tus tareas de hoy»: pendientes de un responsable por fecha; fichas de empresa y oportunidad.
CREATE INDEX activity_owner_due_idx ON crm.activity (tenant_id, owner_id, done, due_at, id);
CREATE INDEX activity_due_idx ON crm.activity (tenant_id, done, due_at, id);
CREATE INDEX activity_company_idx ON crm.activity (tenant_id, company_id);
CREATE INDEX activity_opportunity_idx ON crm.activity (tenant_id, opportunity_id);

ALTER TABLE crm.activity ENABLE ROW LEVEL SECURITY;
ALTER TABLE crm.activity FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON crm.activity
  USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
