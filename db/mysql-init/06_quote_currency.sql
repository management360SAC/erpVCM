-- =====================================================================
-- Migration 06: moneda de la cotización (solo etiqueta, sin conversión)
-- Aplicar manualmente en entornos donde ddl-auto no está en "update".
-- =====================================================================
USE vcm_crm;

ALTER TABLE quotes
  ADD COLUMN IF NOT EXISTS currency VARCHAR(3) NOT NULL DEFAULT 'PEN' COMMENT 'PEN o USD';
