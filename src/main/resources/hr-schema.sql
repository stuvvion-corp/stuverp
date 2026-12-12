-- =====================================================================
-- RR. HH. — esquema idempotente (se aplica tras schema.sql en cada arranque).
-- Aislamiento: toda tabla lleva tenant_id (= org_id del token de Management) y toda consulta lo filtra.
-- Sin FK a tenants: el tenant lo define Management, no la tabla local `tenants` (ERP-F-07).
-- =====================================================================

-- Asignación de roles de RR. HH. a usuarios de Management (sub del JWT). Los permisos de cada rol están en código (HrRole).
CREATE TABLE IF NOT EXISTS hr_role_grants (
    tenant_id   UUID         NOT NULL,
    user_id     UUID         NOT NULL,
    role_code   VARCHAR(40)  NOT NULL,
    granted_by  UUID         NOT NULL,
    granted_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (tenant_id, user_id, role_code)
);

-- Bitácora inmutable de cambios de RR. HH. (historial de cambios organizacionales y del expediente).
CREATE TABLE IF NOT EXISTS hr_audit_events (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL,
    actor_id     UUID         NOT NULL,
    action       VARCHAR(60)  NOT NULL,
    entity_type  VARCHAR(40)  NOT NULL,
    entity_id    UUID         NOT NULL,
    before_state JSONB,
    after_state  JSONB,
    occurred_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS ix_hr_audit_entity ON hr_audit_events (tenant_id, entity_type, entity_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS ix_hr_audit_time ON hr_audit_events (tenant_id, occurred_at DESC);

CREATE TABLE IF NOT EXISTS hr_cost_centers (
    id          UUID          PRIMARY KEY,
    tenant_id   UUID          NOT NULL,
    code        VARCHAR(30)   NOT NULL,
    name        VARCHAR(150)  NOT NULL,
    description TEXT,
    active      BOOLEAN       NOT NULL DEFAULT TRUE,
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_cost_centers_code UNIQUE (tenant_id, code)
);

-- Unidades organizacionales: empresa, sucursal, establecimiento, departamento, área, unidad administrativa.
CREATE TABLE IF NOT EXISTS hr_org_units (
    id                  UUID          PRIMARY KEY,
    tenant_id           UUID          NOT NULL,
    parent_id           UUID          REFERENCES hr_org_units(id),
    unit_type           VARCHAR(20)   NOT NULL,
    code                VARCHAR(30)   NOT NULL,
    name                VARCHAR(150)  NOT NULL,
    description         TEXT,
    cost_center_id      UUID          REFERENCES hr_cost_centers(id),
    manager_employee_id UUID,
    active              BOOLEAN       NOT NULL DEFAULT TRUE,
    version             BIGINT        NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_org_units_code UNIQUE (tenant_id, code),
    CONSTRAINT ck_hr_org_units_type CHECK (unit_type IN ('COMPANY','BRANCH','ESTABLISHMENT','DEPARTMENT','AREA','UNIT'))
);
CREATE INDEX IF NOT EXISTS ix_hr_org_units_parent ON hr_org_units (tenant_id, parent_id);

-- Cargos / puestos con su perfil (descripción, funciones, requisitos), línea de reporte y banda salarial.
CREATE TABLE IF NOT EXISTS hr_positions (
    id                     UUID           PRIMARY KEY,
    tenant_id              UUID           NOT NULL,
    org_unit_id            UUID           NOT NULL REFERENCES hr_org_units(id),
    code                   VARCHAR(30)    NOT NULL,
    title                  VARCHAR(150)   NOT NULL,
    description            TEXT,
    responsibilities       TEXT,
    requirements           TEXT,
    reports_to_position_id UUID           REFERENCES hr_positions(id),
    headcount              INTEGER        NOT NULL DEFAULT 1,
    salary_min             NUMERIC(19,2),
    salary_max             NUMERIC(19,2),
    active                 BOOLEAN        NOT NULL DEFAULT TRUE,
    version                BIGINT         NOT NULL DEFAULT 0,
    created_at             TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at             TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_positions_code UNIQUE (tenant_id, code),
    CONSTRAINT ck_hr_positions_headcount CHECK (headcount >= 1),
    CONSTRAINT ck_hr_positions_band CHECK (salary_min IS NULL OR salary_max IS NULL OR salary_min <= salary_max)
);
CREATE INDEX IF NOT EXISTS ix_hr_positions_unit ON hr_positions (tenant_id, org_unit_id);
