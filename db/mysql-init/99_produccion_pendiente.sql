-- =====================================================================
-- Migración para aplicar en PRODUCCIÓN antes de desplegar el código nuevo.
-- NO se ejecuta automáticamente (no sigue el patrón NN_nombre.sql que usa
-- el docker-entrypoint local) — se corre a mano, una sola vez, contra la
-- base de datos real.
--
-- Solo AGREGA columnas/tablas nuevas: no borra ni modifica datos
-- existentes.
--
-- ⚠️ IMPORTANTE — sintaxis: MySQL 8 NO soporta "ADD COLUMN IF NOT EXISTS"
-- ni "ADD CONSTRAINT IF NOT EXISTS" (lo probé contra un MySQL 8.0.46 real
-- y da error de sintaxis). Por eso este script usa ALTER simple. Es
-- pensado para correrse UNA sola vez. Si algún statement falla con
-- "Duplicate column name" o "Table already exists", significa que esa
-- parte específica ya estaba aplicada — se puede saltar ese statement y
-- seguir con el resto (no correr el archivo entero de un jalón con `mysql
-- < archivo.sql`, sino statement por statement, revisando cada resultado).
--
-- Antes de correr esto, hacer un dump completo:
--   mysqldump -u<user> -p<pass> <db> > backup_pre_migracion_$(date +%Y%m%d).sql
-- =====================================================================

USE vcm_crm;

-- ── 1) Moneda de la cotización (feature nueva) ──────────────────────
ALTER TABLE quotes
  ADD COLUMN currency VARCHAR(3) NOT NULL DEFAULT 'PEN' COMMENT 'PEN o USD';

-- ── 2) Vínculo de la oportunidad con un servicio del catálogo (feature nueva) ─
ALTER TABLE deal
  ADD COLUMN service_id INT NULL;
ALTER TABLE deal
  ADD CONSTRAINT fk_deal_service FOREIGN KEY (service_id) REFERENCES service_catalog(id);

-- ── 3) NPS: distinguir ciclos de un servicio renovado (fix de bug real) ─
ALTER TABLE nps_invites
  ADD COLUMN service_end_date DATE NULL;

-- ── 4) Meta Lead Ads: idempotencia de webhooks (fix de bug real) ────
ALTER TABLE leads
  ADD COLUMN external_lead_id VARCHAR(100) NULL;
ALTER TABLE leads
  ADD CONSTRAINT uk_leads_external_lead_id UNIQUE (external_lead_id);

-- ── 4b) Leads creados manualmente desde el CRM no tienen formulario (fix de bug real) ─
-- CONFIRMADO contra producción (27/08/2026): esta columna SÍ es NOT NULL ahí,
-- a diferencia de leads.status y quote_status_log.changed_by, que ya estaban
-- bien en producción y NO necesitan ningún cambio.
ALTER TABLE leads MODIFY COLUMN form_id INT NULL;

-- ── 5) Módulo Proyectos (feature nueva) ─────────────────────────────
CREATE TABLE IF NOT EXISTS projects (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  org_id        INT NOT NULL DEFAULT 1,
  code          VARCHAR(20) NOT NULL UNIQUE,
  name          VARCHAR(200) NOT NULL,
  client_id     INT NULL,
  owner_name    VARCHAR(150) NULL,
  budget_total  DECIMAL(12,2) NULL,
  progress      INT NOT NULL DEFAULT 0,
  status        VARCHAR(20) NOT NULL DEFAULT 'PENDIENTE',
  start_date    DATE NULL,
  end_date      DATE NULL,
  created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at    DATETIME NULL ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_projects_client (client_id),
  CONSTRAINT fk_projects_client FOREIGN KEY (client_id) REFERENCES clients(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 6) Módulo Cronogramas (feature nueva) ───────────────────────────
CREATE TABLE IF NOT EXISTS schedules (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  org_id      INT NOT NULL DEFAULT 1,
  code        VARCHAR(20) NOT NULL UNIQUE,
  project_id  BIGINT NOT NULL,
  owner_name  VARCHAR(150) NULL,
  start_date  DATE NULL,
  end_date    DATE NULL,
  status      VARCHAR(20) NOT NULL DEFAULT 'PENDIENTE',
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME NULL ON UPDATE CURRENT_TIMESTAMP,
  CONSTRAINT fk_schedules_project FOREIGN KEY (project_id) REFERENCES projects(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS schedule_tasks (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  schedule_id  BIGINT NOT NULL,
  name         VARCHAR(200) NOT NULL,
  done         TINYINT(1) NOT NULL DEFAULT 0,
  due_date     DATE NULL,
  sort_order   INT NOT NULL DEFAULT 0,
  CONSTRAINT fk_schedule_tasks_schedule FOREIGN KEY (schedule_id) REFERENCES schedules(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Secuencia genérica de códigos correlativos (PRY-2026-0001, CRG-2026-0001, ...)
CREATE TABLE IF NOT EXISTS sequence_counters (
  seq_key   VARCHAR(40) PRIMARY KEY,
  next_val  INT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ── 7) Permisos por rol — persistencia de la pantalla "Permisos del Rol" ──
-- (feature nueva; ver nota en RoleController: hoy solo guarda/lee datos,
--  todavía no está conectada a la autorización real por @PreAuthorize)
CREATE TABLE IF NOT EXISTS role_permission (
  id          INT AUTO_INCREMENT PRIMARY KEY,
  role_id     INT NOT NULL,
  permission  VARCHAR(60) NOT NULL,
  KEY idx_role_permission_role (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;


-- =====================================================================
-- Verificado contra producción (95.216.168.66) el 27/08/2026 antes de
-- escribir este script:
--   - leads.status: ya incluye NEW/IN_PROGRESS/CONTACTED/CONVERTED/
--     DISCARDED (además de valores viejos QUALIFIED/WON/LOST) → OK, no
--     se toca.
--   - quote_status_log.changed_by: ya es NULLABLE → OK, no se toca.
--   - quotes.currency, deal.service_id, nps_invites.service_end_date,
--     leads.external_lead_id, projects, schedules, schedule_tasks,
--     sequence_counters, role_permission: confirmado que NO existen →
--     los agrega este script.
--   - leads.form_id: confirmado NOT NULL → este script lo corrige.
-- =====================================================================
