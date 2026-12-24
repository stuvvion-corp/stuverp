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

-- =====================================================================
-- Expediente del colaborador (sección 4.3). Evoluciona la tabla heredada `employees` sin perder datos.
-- =====================================================================
-- El tenant lo define Management (org_id); la FK a la tabla local `tenants` impedía registrar empleados (ERP-F-20).
ALTER TABLE employees DROP CONSTRAINT IF EXISTS employees_tenant_id_fkey;
-- La identificación era única entre TODOS los tenants (fuga/colisión entre empresas); ahora es única por tenant.
ALTER TABLE employees DROP CONSTRAINT IF EXISTS employees_tax_id_key;
CREATE UNIQUE INDEX IF NOT EXISTS ux_employees_tenant_tax ON employees (tenant_id, tax_id);
ALTER TABLE employees ADD COLUMN IF NOT EXISTS id_type VARCHAR(10) NOT NULL DEFAULT 'CEDULA';
ALTER TABLE employees ADD COLUMN IF NOT EXISTS personal_email VARCHAR(255);
ALTER TABLE employees ADD COLUMN IF NOT EXISTS phone VARCHAR(30);
ALTER TABLE employees ADD COLUMN IF NOT EXISTS address TEXT;
ALTER TABLE employees ADD COLUMN IF NOT EXISTS birth_date DATE;
ALTER TABLE employees ADD COLUMN IF NOT EXISTS nationality VARCHAR(2);
ALTER TABLE employees ADD COLUMN IF NOT EXISTS status VARCHAR(12) NOT NULL DEFAULT 'ACTIVE';
ALTER TABLE employees ADD COLUMN IF NOT EXISTS position_id UUID;
ALTER TABLE employees ADD COLUMN IF NOT EXISTS org_unit_id UUID;
ALTER TABLE employees ADD COLUMN IF NOT EXISTS manager_id UUID;
ALTER TABLE employees ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE employees ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW();
CREATE INDEX IF NOT EXISTS ix_employees_tenant_status ON employees (tenant_id, status);
CREATE INDEX IF NOT EXISTS ix_employees_tenant_unit ON employees (tenant_id, org_unit_id);
CREATE INDEX IF NOT EXISTS ix_employees_tenant_position ON employees (tenant_id, position_id);

-- Historial de cargos, unidad, jefe y salario (vigencias). Una sola asignación abierta por colaborador.
CREATE TABLE IF NOT EXISTS hr_employee_assignments (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    employee_id    UUID          NOT NULL REFERENCES employees(id),
    position_id    UUID,
    org_unit_id    UUID,
    manager_id     UUID,
    base_salary    NUMERIC(19,2) NOT NULL,
    effective_from DATE          NOT NULL,
    effective_to   DATE,
    reason         VARCHAR(30)   NOT NULL,
    notes          TEXT,
    created_by     UUID          NOT NULL,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_assign_dates CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT ck_hr_assign_salary CHECK (base_salary > 0)
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_assign_open ON hr_employee_assignments (employee_id) WHERE effective_to IS NULL;
CREATE INDEX IF NOT EXISTS ix_hr_assign_employee ON hr_employee_assignments (tenant_id, employee_id, effective_from DESC);

CREATE TABLE IF NOT EXISTS hr_emergency_contacts (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    employee_id  UUID          NOT NULL REFERENCES employees(id),
    full_name    VARCHAR(150)  NOT NULL,
    relationship VARCHAR(40)   NOT NULL,
    phone        VARCHAR(30)   NOT NULL,
    email        VARCHAR(255),
    is_primary   BOOLEAN       NOT NULL DEFAULT FALSE,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS ix_hr_contacts_employee ON hr_emergency_contacts (tenant_id, employee_id);

-- =====================================================================
-- Formación, certificaciones y datos bancarios (sección 4.3).
-- =====================================================================
CREATE TABLE IF NOT EXISTS hr_employee_education (
    id            UUID          PRIMARY KEY,
    tenant_id     UUID          NOT NULL,
    employee_id   UUID          NOT NULL REFERENCES employees(id),
    level         VARCHAR(20)   NOT NULL,
    institution   VARCHAR(200)  NOT NULL,
    title         VARCHAR(200)  NOT NULL,
    field         VARCHAR(150),
    start_date    DATE,
    end_date      DATE,
    completed     BOOLEAN       NOT NULL DEFAULT FALSE,
    registration_number VARCHAR(60),
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_edu_dates CHECK (end_date IS NULL OR start_date IS NULL OR end_date >= start_date)
);
CREATE INDEX IF NOT EXISTS ix_hr_edu_employee ON hr_employee_education (tenant_id, employee_id);

CREATE TABLE IF NOT EXISTS hr_employee_certifications (
    id            UUID          PRIMARY KEY,
    tenant_id     UUID          NOT NULL,
    employee_id   UUID          NOT NULL REFERENCES employees(id),
    name          VARCHAR(200)  NOT NULL,
    issuer        VARCHAR(200)  NOT NULL,
    credential_id VARCHAR(100),
    issued_on     DATE          NOT NULL,
    expires_on    DATE,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_cert_dates CHECK (expires_on IS NULL OR expires_on >= issued_on)
);
CREATE INDEX IF NOT EXISTS ix_hr_cert_employee ON hr_employee_certifications (tenant_id, employee_id);
CREATE INDEX IF NOT EXISTS ix_hr_cert_expiry ON hr_employee_certifications (tenant_id, expires_on);

-- Número de cuenta cifrado (AES-256-GCM, AAD = tenant|empleado); solo se guardan en claro los 4 últimos dígitos.
CREATE TABLE IF NOT EXISTS hr_employee_bank_accounts (
    id                 UUID          PRIMARY KEY,
    tenant_id          UUID          NOT NULL,
    employee_id        UUID          NOT NULL REFERENCES employees(id),
    bank_name          VARCHAR(150)  NOT NULL,
    account_type       VARCHAR(12)   NOT NULL,
    account_number_enc TEXT          NOT NULL,
    account_last4      VARCHAR(4)    NOT NULL,
    holder_name        VARCHAR(150)  NOT NULL,
    active             BOOLEAN       NOT NULL DEFAULT TRUE,
    created_by         UUID          NOT NULL,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    deactivated_at     TIMESTAMPTZ,
    CONSTRAINT ck_hr_bank_type CHECK (account_type IN ('SAVINGS','CHECKING'))
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_bank_active ON hr_employee_bank_accounts (employee_id) WHERE active;
CREATE INDEX IF NOT EXISTS ix_hr_bank_employee ON hr_employee_bank_accounts (tenant_id, employee_id);

-- =====================================================================
-- Documentos del expediente con versiones (sección 4.3). El binario vive en S3; aquí metadatos + SHA-256.
-- =====================================================================
CREATE TABLE IF NOT EXISTS hr_employee_documents (
    id              UUID          PRIMARY KEY,
    tenant_id       UUID          NOT NULL,
    employee_id     UUID          NOT NULL REFERENCES employees(id),
    category        VARCHAR(20)   NOT NULL,
    title           VARCHAR(200)  NOT NULL,
    current_version INTEGER       NOT NULL,
    archived        BOOLEAN       NOT NULL DEFAULT FALSE,
    created_by      UUID          NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS ix_hr_docs_employee ON hr_employee_documents (tenant_id, employee_id);

CREATE TABLE IF NOT EXISTS hr_employee_document_versions (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    document_id  UUID          NOT NULL REFERENCES hr_employee_documents(id),
    version      INTEGER       NOT NULL,
    storage_key  VARCHAR(400)  NOT NULL,
    file_name    VARCHAR(255)  NOT NULL,
    content_type VARCHAR(100)  NOT NULL,
    size_bytes   BIGINT        NOT NULL,
    sha256       CHAR(64)      NOT NULL,
    note         TEXT,
    uploaded_by  UUID          NOT NULL,
    uploaded_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_doc_version UNIQUE (document_id, version)
);

-- =====================================================================
-- Competencias y experiencia laboral previa (sección 4.3).
-- =====================================================================
CREATE TABLE IF NOT EXISTS hr_employee_competencies (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    employee_id  UUID          NOT NULL REFERENCES employees(id),
    name         VARCHAR(120)  NOT NULL,
    category     VARCHAR(20)   NOT NULL,
    level        SMALLINT      NOT NULL,
    source       VARCHAR(20)   NOT NULL,
    assessed_on  DATE          NOT NULL,
    notes        TEXT,
    created_by   UUID          NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_comp_level CHECK (level BETWEEN 1 AND 5)
);
CREATE INDEX IF NOT EXISTS ix_hr_comp_employee ON hr_employee_competencies (tenant_id, employee_id);
CREATE INDEX IF NOT EXISTS ix_hr_comp_name ON hr_employee_competencies (tenant_id, lower(name));

CREATE TABLE IF NOT EXISTS hr_employee_experience (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    employee_id  UUID          NOT NULL REFERENCES employees(id),
    company      VARCHAR(200)  NOT NULL,
    job_title    VARCHAR(150)  NOT NULL,
    start_date   DATE          NOT NULL,
    end_date     DATE,
    description  TEXT,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_exp_dates CHECK (end_date IS NULL OR end_date >= start_date)
);
CREATE INDEX IF NOT EXISTS ix_hr_exp_employee ON hr_employee_experience (tenant_id, employee_id);

-- =====================================================================
-- Asistencia (sección 4.5). `attendance_records` heredada (sin tenant) queda sin uso.
-- =====================================================================
-- Vínculo colaborador ↔ usuario de Management (sub del JWT) para autoservicio (marcación propia).
ALTER TABLE employees ADD COLUMN IF NOT EXISTS user_id UUID;
CREATE UNIQUE INDEX IF NOT EXISTS ux_employees_tenant_user ON employees (tenant_id, user_id) WHERE user_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS hr_work_schedules (
    id                UUID          PRIMARY KEY,
    tenant_id         UUID          NOT NULL,
    code              VARCHAR(30)   NOT NULL,
    name              VARCHAR(150)  NOT NULL,
    time_zone         VARCHAR(60)   NOT NULL,
    tolerance_minutes INTEGER       NOT NULL DEFAULT 0,
    active            BOOLEAN       NOT NULL DEFAULT TRUE,
    version           BIGINT        NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_schedules_code UNIQUE (tenant_id, code),
    CONSTRAINT ck_hr_schedules_tol CHECK (tolerance_minutes BETWEEN 0 AND 240)
);

-- Un tramo por día de la semana (1 = lunes … 7 = domingo). end_time <= start_time ⇒ cruza medianoche.
CREATE TABLE IF NOT EXISTS hr_work_schedule_days (
    schedule_id   UUID     NOT NULL REFERENCES hr_work_schedules(id) ON DELETE CASCADE,
    day_of_week   SMALLINT NOT NULL,
    start_time    TIME     NOT NULL,
    end_time      TIME     NOT NULL,
    break_minutes INTEGER  NOT NULL DEFAULT 0,
    PRIMARY KEY (schedule_id, day_of_week),
    CONSTRAINT ck_hr_sched_day CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT ck_hr_sched_break CHECK (break_minutes >= 0)
);

CREATE TABLE IF NOT EXISTS hr_employee_schedules (
    id             UUID        PRIMARY KEY,
    tenant_id      UUID        NOT NULL,
    employee_id    UUID        NOT NULL REFERENCES employees(id),
    schedule_id    UUID        NOT NULL REFERENCES hr_work_schedules(id),
    effective_from DATE        NOT NULL,
    effective_to   DATE,
    created_by     UUID        NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_emp_sched_dates CHECK (effective_to IS NULL OR effective_to >= effective_from)
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_emp_sched_open ON hr_employee_schedules (employee_id) WHERE effective_to IS NULL;
CREATE INDEX IF NOT EXISTS ix_hr_emp_sched ON hr_employee_schedules (tenant_id, employee_id, effective_from);

-- Feriados y días de descanso obligatorio por tenant: se cargan como datos (no en código).
CREATE TABLE IF NOT EXISTS hr_holidays (
    id         UUID         PRIMARY KEY,
    tenant_id  UUID         NOT NULL,
    holiday_on DATE         NOT NULL,
    name       VARCHAR(150) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_holidays UNIQUE (tenant_id, holiday_on)
);

-- Marcaciones inmutables. Las correcciones son nuevas marcaciones MANUAL con motivo (auditadas), o anulaciones.
CREATE TABLE IF NOT EXISTS hr_attendance_punches (
    id            UUID             PRIMARY KEY,
    tenant_id     UUID             NOT NULL,
    employee_id   UUID             NOT NULL REFERENCES employees(id),
    punched_at    TIMESTAMPTZ      NOT NULL,
    punch_type    VARCHAR(3)       NOT NULL,
    source        VARCHAR(10)      NOT NULL,
    external_id   VARCHAR(100),
    latitude      DOUBLE PRECISION,
    longitude     DOUBLE PRECISION,
    ip_address    VARCHAR(45),
    reason        TEXT,
    recorded_by   UUID             NOT NULL,
    voided        BOOLEAN          NOT NULL DEFAULT FALSE,
    void_reason   TEXT,
    created_at    TIMESTAMPTZ      NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_punch_type CHECK (punch_type IN ('IN','OUT')),
    CONSTRAINT ck_hr_punch_source CHECK (source IN ('SELF','MANUAL','DEVICE'))
);
CREATE INDEX IF NOT EXISTS ix_hr_punch_emp_time ON hr_attendance_punches (tenant_id, employee_id, punched_at);
-- Idempotencia para dispositivos/integraciones: el mismo external_id no se registra dos veces.
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_punch_external ON hr_attendance_punches (tenant_id, source, external_id) WHERE external_id IS NOT NULL;

-- =====================================================================
-- Incremento 7: permisos, licencias y vacaciones con aprobación
-- =====================================================================

-- Tipos de ausencia por tenant (datos, no código): vacaciones, permisos, licencias, etc.
CREATE TABLE IF NOT EXISTS hr_leave_types (
    id                 UUID         PRIMARY KEY,
    tenant_id          UUID         NOT NULL,
    code               VARCHAR(30)  NOT NULL,
    name               VARCHAR(150) NOT NULL,
    unit               VARCHAR(5)   NOT NULL,
    count_mode         VARCHAR(10)  NOT NULL,
    paid               BOOLEAN      NOT NULL,
    deducts_vacation   BOOLEAN      NOT NULL DEFAULT FALSE,
    requires_document  BOOLEAN      NOT NULL DEFAULT FALSE,
    active             BOOLEAN      NOT NULL DEFAULT TRUE,
    version            BIGINT       NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_leave_types_code UNIQUE (tenant_id, code),
    CONSTRAINT ck_hr_leave_unit CHECK (unit IN ('DAYS','HOURS')),
    CONSTRAINT ck_hr_leave_count CHECK (count_mode IN ('CALENDAR','WORKING')),
    CONSTRAINT ck_hr_leave_vac_days CHECK (NOT deducts_vacation OR unit = 'DAYS')
);

-- Política de vacaciones versionada por vigencia (los valores legales se configuran, no se codifican).
CREATE TABLE IF NOT EXISTS hr_vacation_policies (
    id                   UUID        PRIMARY KEY,
    tenant_id            UUID        NOT NULL,
    effective_from       DATE        NOT NULL,
    base_days            INTEGER     NOT NULL,
    extra_after_years    INTEGER     NOT NULL,
    extra_days_per_year  INTEGER     NOT NULL,
    max_extra_days       INTEGER     NOT NULL,
    legal_reference      VARCHAR(200),
    created_by           UUID        NOT NULL,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_vac_policy UNIQUE (tenant_id, effective_from),
    CONSTRAINT ck_hr_vac_policy CHECK (base_days >= 0 AND extra_after_years >= 0 AND extra_days_per_year >= 0 AND max_extra_days >= 0)
);

-- Ajustes de saldo (saldos iniciales migrados, correcciones) con motivo; append-only.
CREATE TABLE IF NOT EXISTS hr_leave_adjustments (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    employee_id  UUID          NOT NULL REFERENCES employees(id),
    days         NUMERIC(7,2)  NOT NULL,
    reason       TEXT          NOT NULL,
    created_by   UUID          NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_leave_adj CHECK (days <> 0)
);
CREATE INDEX IF NOT EXISTS ix_hr_leave_adj ON hr_leave_adjustments (tenant_id, employee_id);

CREATE TABLE IF NOT EXISTS hr_leave_requests (
    id                UUID          PRIMARY KEY,
    tenant_id         UUID          NOT NULL,
    employee_id       UUID          NOT NULL REFERENCES employees(id),
    leave_type_id     UUID          NOT NULL REFERENCES hr_leave_types(id),
    start_date        DATE          NOT NULL,
    end_date          DATE          NOT NULL,
    start_time        TIME,
    end_time          TIME,
    quantity          NUMERIC(7,2)  NOT NULL,
    unit              VARCHAR(5)    NOT NULL,
    deducts_vacation  BOOLEAN       NOT NULL,
    status            VARCHAR(10)   NOT NULL,
    reason            TEXT,
    document_id       UUID          REFERENCES hr_employee_documents(id),
    requested_by      UUID          NOT NULL,
    decided_by        UUID,
    decided_at        TIMESTAMPTZ,
    decision_comment  TEXT,
    version           BIGINT        NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_leave_req_dates CHECK (end_date >= start_date),
    CONSTRAINT ck_hr_leave_req_status CHECK (status IN ('PENDING','APPROVED','REJECTED','CANCELLED')),
    CONSTRAINT ck_hr_leave_req_qty CHECK (quantity > 0)
);
CREATE INDEX IF NOT EXISTS ix_hr_leave_req_emp ON hr_leave_requests (tenant_id, employee_id, start_date);
CREATE INDEX IF NOT EXISTS ix_hr_leave_req_status ON hr_leave_requests (tenant_id, status);

-- =====================================================================
-- Incremento 8: nómina parametrizable (Ecuador)
-- =====================================================================

-- Parámetros legales versionados por vigencia (SBU, tasas IESS, recargos, etc.). Append-only.
CREATE TABLE IF NOT EXISTS hr_payroll_parameters (
    id              UUID           PRIMARY KEY,
    tenant_id       UUID           NOT NULL,
    param_key       VARCHAR(40)    NOT NULL,
    effective_from  DATE           NOT NULL,
    value           NUMERIC(14,6)  NOT NULL,
    legal_reference VARCHAR(200),
    created_by      UUID           NOT NULL,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_payroll_param UNIQUE (tenant_id, param_key, effective_from)
);

-- Tabla de impuesto a la renta por año fiscal (publicada por el SRI; se carga como dato).
CREATE TABLE IF NOT EXISTS hr_income_tax_brackets (
    id            UUID           PRIMARY KEY,
    tenant_id     UUID           NOT NULL,
    fiscal_year   INTEGER        NOT NULL,
    lower_bound   NUMERIC(14,2)  NOT NULL,
    upper_bound   NUMERIC(14,2),
    base_tax      NUMERIC(14,2)  NOT NULL,
    marginal_rate NUMERIC(7,6)   NOT NULL,
    created_by    UUID           NOT NULL,
    created_at    TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_tax_bracket UNIQUE (tenant_id, fiscal_year, lower_bound),
    CONSTRAINT ck_hr_tax_bracket CHECK (lower_bound >= 0 AND (upper_bound IS NULL OR upper_bound > lower_bound)
        AND base_tax >= 0 AND marginal_rate >= 0 AND marginal_rate < 1)
);

-- Elecciones del colaborador: mensualizar décimos y fondos de reserva; rebaja anual de IR por gastos personales.
CREATE TABLE IF NOT EXISTS hr_employee_payroll_settings (
    employee_id           UUID           PRIMARY KEY REFERENCES employees(id),
    tenant_id             UUID           NOT NULL,
    thirteenth_monthly    BOOLEAN        NOT NULL,
    fourteenth_monthly    BOOLEAN        NOT NULL,
    reserve_fund_monthly  BOOLEAN        NOT NULL,
    annual_tax_rebate     NUMERIC(12,2)  NOT NULL DEFAULT 0,
    version               BIGINT         NOT NULL DEFAULT 0,
    updated_by            UUID           NOT NULL,
    updated_at            TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_pay_settings CHECK (annual_tax_rebate >= 0)
);

-- Novedades del período (comisiones, bonos, horas extra aprobadas, anticipos, préstamos, descuentos).
CREATE TABLE IF NOT EXISTS hr_payroll_items (
    id           UUID           PRIMARY KEY,
    tenant_id    UUID           NOT NULL,
    employee_id  UUID           NOT NULL REFERENCES employees(id),
    period       DATE           NOT NULL,
    concept      VARCHAR(30)    NOT NULL,
    quantity     NUMERIC(10,2),
    amount       NUMERIC(12,2),
    description  VARCHAR(300),
    created_by   UUID           NOT NULL,
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_pay_item CHECK ((quantity IS NULL) <> (amount IS NULL) AND COALESCE(quantity, amount) > 0)
);
CREATE INDEX IF NOT EXISTS ix_hr_pay_items ON hr_payroll_items (tenant_id, period, employee_id);

CREATE TABLE IF NOT EXISTS hr_payroll_runs (
    id             UUID           PRIMARY KEY,
    tenant_id      UUID           NOT NULL,
    period         DATE           NOT NULL,
    status         VARCHAR(10)    NOT NULL,
    employees      INTEGER        NOT NULL DEFAULT 0,
    total_gross    NUMERIC(14,2)  NOT NULL DEFAULT 0,
    total_net      NUMERIC(14,2)  NOT NULL DEFAULT 0,
    total_employer NUMERIC(14,2)  NOT NULL DEFAULT 0,
    calculated_by  UUID,
    calculated_at  TIMESTAMPTZ,
    approved_by    UUID,
    approved_at    TIMESTAMPTZ,
    version        BIGINT         NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_payroll_run UNIQUE (tenant_id, period),
    CONSTRAINT ck_hr_payroll_run CHECK (status IN ('DRAFT','CALCULATED','APPROVED'))
);

-- Resultado por colaborador; el detalle (conceptos y parámetros usados) queda en jsonb para trazabilidad.
CREATE TABLE IF NOT EXISTS hr_payroll_lines (
    id            UUID           PRIMARY KEY,
    tenant_id     UUID           NOT NULL,
    run_id        UUID           NOT NULL REFERENCES hr_payroll_runs(id) ON DELETE CASCADE,
    employee_id   UUID           NOT NULL REFERENCES employees(id),
    days_paid     NUMERIC(5,2)   NOT NULL,
    gross         NUMERIC(12,2)  NOT NULL,
    deductions    NUMERIC(12,2)  NOT NULL,
    net           NUMERIC(12,2)  NOT NULL,
    employer_cost NUMERIC(12,2)  NOT NULL,
    detail        JSONB          NOT NULL,
    CONSTRAINT ux_hr_payroll_line UNIQUE (run_id, employee_id)
);
CREATE INDEX IF NOT EXISTS ix_hr_payroll_lines_emp ON hr_payroll_lines (tenant_id, employee_id);

-- =====================================================================
-- Incremento 9: desvinculación y liquidación
-- =====================================================================

-- Tipos de salida por tenant con sus reglas de liquidación (datos; la referencia legal se registra con el tipo).
CREATE TABLE IF NOT EXISTS hr_separation_types (
    id                        UUID          PRIMARY KEY,
    tenant_id                 UUID          NOT NULL,
    code                      VARCHAR(30)   NOT NULL,
    name                      VARCHAR(150)  NOT NULL,
    self_service              BOOLEAN       NOT NULL DEFAULT FALSE,
    pays_unused_vacation      BOOLEAN       NOT NULL DEFAULT TRUE,
    severance_rate_per_year   NUMERIC(7,6),
    indemnity_enabled         BOOLEAN       NOT NULL DEFAULT FALSE,
    indemnity_years_threshold INTEGER,
    indemnity_min_months      NUMERIC(6,2),
    indemnity_months_per_year NUMERIC(6,2),
    indemnity_max_months      NUMERIC(6,2),
    round_up_partial_years    BOOLEAN       NOT NULL DEFAULT FALSE,
    legal_reference           VARCHAR(200),
    active                    BOOLEAN       NOT NULL DEFAULT TRUE,
    version                   BIGINT        NOT NULL DEFAULT 0,
    created_at                TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at                TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_sep_types UNIQUE (tenant_id, code),
    CONSTRAINT ck_hr_sep_indemnity CHECK (NOT indemnity_enabled OR (indemnity_years_threshold IS NOT NULL AND indemnity_min_months IS NOT NULL
        AND indemnity_months_per_year IS NOT NULL AND indemnity_max_months IS NOT NULL))
);

CREATE TABLE IF NOT EXISTS hr_separations (
    id                UUID          PRIMARY KEY,
    tenant_id         UUID          NOT NULL,
    employee_id       UUID          NOT NULL REFERENCES employees(id),
    type_id           UUID          NOT NULL REFERENCES hr_separation_types(id),
    status            VARCHAR(10)   NOT NULL,
    notice_date       DATE          NOT NULL,
    last_working_day  DATE          NOT NULL,
    reason            TEXT,
    requested_by      UUID          NOT NULL,
    decided_by        UUID,
    decided_at        TIMESTAMPTZ,
    decision_comment  TEXT,
    closed_by         UUID,
    closed_at         TIMESTAMPTZ,
    version           BIGINT        NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_sep_status CHECK (status IN ('REQUESTED','APPROVED','REJECTED','CANCELLED','CLOSED')),
    CONSTRAINT ck_hr_sep_dates CHECK (last_working_day >= notice_date)
);
-- Un solo proceso abierto por colaborador.
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_sep_open ON hr_separations (employee_id) WHERE status IN ('REQUESTED','APPROVED');
CREATE INDEX IF NOT EXISTS ix_hr_sep_tenant ON hr_separations (tenant_id, status, last_working_day);

CREATE TABLE IF NOT EXISTS hr_separation_tasks (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    separation_id  UUID          NOT NULL REFERENCES hr_separations(id),
    kind           VARCHAR(20)   NOT NULL,
    description    VARCHAR(300)  NOT NULL,
    done           BOOLEAN       NOT NULL DEFAULT FALSE,
    notes          TEXT,
    done_by        UUID,
    done_at        TIMESTAMPTZ,
    version        BIGINT        NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS ix_hr_sep_tasks ON hr_separation_tasks (tenant_id, separation_id);

-- Ajustes manuales de la liquidación (p. ej. saldo de préstamo, bono pactado), con descripción y autor.
CREATE TABLE IF NOT EXISTS hr_separation_adjustments (
    id             UUID           PRIMARY KEY,
    tenant_id      UUID           NOT NULL,
    separation_id  UUID           NOT NULL REFERENCES hr_separations(id),
    kind           VARCHAR(10)    NOT NULL,
    amount         NUMERIC(12,2)  NOT NULL,
    description    VARCHAR(300)   NOT NULL,
    created_by     UUID           NOT NULL,
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_sep_adj CHECK (kind IN ('EARNING','DEDUCTION') AND amount > 0)
);

-- Liquidación calculada: conceptos y datos de entrada en jsonb para reproducirla y auditarla.
CREATE TABLE IF NOT EXISTS hr_settlements (
    id               UUID           PRIMARY KEY,
    tenant_id        UUID           NOT NULL,
    separation_id    UUID           NOT NULL UNIQUE REFERENCES hr_separations(id),
    status           VARCHAR(10)    NOT NULL,
    total_earnings   NUMERIC(12,2)  NOT NULL,
    total_deductions NUMERIC(12,2)  NOT NULL,
    net              NUMERIC(12,2)  NOT NULL,
    detail           JSONB          NOT NULL,
    calculated_by    UUID           NOT NULL,
    calculated_at    TIMESTAMPTZ    NOT NULL,
    approved_by      UUID,
    approved_at      TIMESTAMPTZ,
    version          BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT ck_hr_settlement CHECK (status IN ('CALCULATED','APPROVED'))
);

-- =====================================================================
-- Incremento 10: plantillas, contratos y firma electrónica
-- =====================================================================

-- Plantillas XHTML versionadas e inmutables: una edición crea una versión nueva.
CREATE TABLE IF NOT EXISTS hr_document_templates (
    id          UUID          PRIMARY KEY,
    tenant_id   UUID          NOT NULL,
    code        VARCHAR(30)   NOT NULL,
    version     INTEGER       NOT NULL,
    name        VARCHAR(150)  NOT NULL,
    kind        VARCHAR(20)   NOT NULL,
    body        TEXT          NOT NULL,
    active      BOOLEAN       NOT NULL DEFAULT TRUE,
    created_by  UUID          NOT NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_templates UNIQUE (tenant_id, code, version)
);

CREATE TABLE IF NOT EXISTS hr_contracts (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    employee_id    UUID          NOT NULL REFERENCES employees(id),
    parent_id      UUID          REFERENCES hr_contracts(id),
    relation       VARCHAR(10)   NOT NULL,
    contract_type  VARCHAR(30)   NOT NULL,
    template_id    UUID          NOT NULL REFERENCES hr_document_templates(id),
    document_id    UUID          NOT NULL REFERENCES hr_employee_documents(id),
    start_date     DATE          NOT NULL,
    end_date       DATE,
    status         VARCHAR(15)   NOT NULL,
    status_reason  TEXT,
    created_by     UUID          NOT NULL,
    version        BIGINT        NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_contract_rel CHECK (relation IN ('ORIGINAL','ADDENDUM','RENEWAL') AND (relation = 'ORIGINAL') = (parent_id IS NULL)),
    CONSTRAINT ck_hr_contract_status CHECK (status IN ('DRAFT','IN_SIGNATURE','SIGNED','TERMINATED','CANCELLED')),
    CONSTRAINT ck_hr_contract_dates CHECK (end_date IS NULL OR end_date >= start_date)
);
CREATE INDEX IF NOT EXISTS ix_hr_contracts_emp ON hr_contracts (tenant_id, employee_id);

-- Solicitud de firma sobre una versión concreta del documento; firmantes ordenados (secuencial o paralelo).
CREATE TABLE IF NOT EXISTS hr_signature_requests (
    id                UUID          PRIMARY KEY,
    tenant_id         UUID          NOT NULL,
    employee_id       UUID          NOT NULL REFERENCES employees(id),
    document_id       UUID          NOT NULL REFERENCES hr_employee_documents(id),
    base_version      INTEGER       NOT NULL,
    current_version   INTEGER       NOT NULL,
    contract_id       UUID          REFERENCES hr_contracts(id),
    provider          VARCHAR(20)   NOT NULL,
    sequential        BOOLEAN       NOT NULL,
    status            VARCHAR(10)   NOT NULL,
    expires_at        TIMESTAMPTZ   NOT NULL,
    status_reason     TEXT,
    created_by        UUID          NOT NULL,
    version           BIGINT        NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_sig_status CHECK (status IN ('PENDING','COMPLETED','REJECTED','EXPIRED','CANCELLED'))
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_sig_open ON hr_signature_requests (document_id) WHERE status = 'PENDING';

CREATE TABLE IF NOT EXISTS hr_signature_signers (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    request_id     UUID          NOT NULL REFERENCES hr_signature_requests(id),
    sign_order     INTEGER       NOT NULL,
    role           VARCHAR(10)   NOT NULL,
    full_name      VARCHAR(200)  NOT NULL,
    id_number      VARCHAR(20)   NOT NULL,
    email          VARCHAR(200),
    status         VARCHAR(10)   NOT NULL,
    signed_at      TIMESTAMPTZ,
    signed_version INTEGER,
    evidence       JSONB,
    reason         TEXT,
    CONSTRAINT ck_hr_signer_status CHECK (status IN ('PENDING','SIGNED','REJECTED'))
);
CREATE INDEX IF NOT EXISTS ix_hr_signers ON hr_signature_signers (tenant_id, request_id, sign_order);

-- ---------------- Reclutamiento (ATS, §4.2) ----------------
CREATE TABLE IF NOT EXISTS hr_job_requisitions (
    id                 UUID          PRIMARY KEY,
    tenant_id          UUID          NOT NULL,
    position_id        UUID          NOT NULL REFERENCES hr_positions(id),
    org_unit_id        UUID          NOT NULL REFERENCES hr_org_units(id),
    openings           INTEGER       NOT NULL CHECK (openings BETWEEN 1 AND 500),
    justification      TEXT          NOT NULL,
    contract_type      VARCHAR(30)   NOT NULL,
    salary_min         NUMERIC(12,2) NOT NULL,
    salary_max         NUMERIC(12,2) NOT NULL,
    competencies       JSONB         NOT NULL,
    status             VARCHAR(20)   NOT NULL,
    area_approved_by   UUID,
    area_approved_at   TIMESTAMPTZ,
    budget_approved_by UUID,
    budget_approved_at TIMESTAMPTZ,
    decision_comment   TEXT,
    requested_by       UUID          NOT NULL,
    version            BIGINT        NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_req_status CHECK (status IN ('DRAFT','PENDING_APPROVAL','APPROVED','REJECTED','CANCELLED')),
    CONSTRAINT ck_hr_req_salary CHECK (salary_min > 0 AND salary_max >= salary_min)
);
CREATE INDEX IF NOT EXISTS ix_hr_req_tenant ON hr_job_requisitions (tenant_id, status);

CREATE TABLE IF NOT EXISTS hr_vacancies (
    id              UUID          PRIMARY KEY,
    tenant_id       UUID          NOT NULL,
    requisition_id  UUID          NOT NULL REFERENCES hr_job_requisitions(id),
    position_id     UUID          NOT NULL REFERENCES hr_positions(id),
    org_unit_id     UUID          NOT NULL REFERENCES hr_org_units(id),
    title           VARCHAR(150)  NOT NULL,
    description     TEXT,
    requirements    TEXT,
    openings        INTEGER       NOT NULL CHECK (openings >= 1),
    filled          INTEGER       NOT NULL DEFAULT 0 CHECK (filled >= 0),
    contract_type   VARCHAR(30)   NOT NULL,
    published       BOOLEAN       NOT NULL DEFAULT FALSE,
    closes_on       DATE,
    status          VARCHAR(10)   NOT NULL,
    created_by      UUID          NOT NULL,
    version         BIGINT        NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_vac_status CHECK (status IN ('OPEN','ON_HOLD','CLOSED','FILLED')),
    CONSTRAINT ck_hr_vac_filled CHECK (filled <= openings)
);
CREATE INDEX IF NOT EXISTS ix_hr_vac_tenant ON hr_vacancies (tenant_id, status);

CREATE TABLE IF NOT EXISTS hr_pipeline_stages (
    id         UUID         PRIMARY KEY,
    tenant_id  UUID         NOT NULL,
    code       VARCHAR(30)  NOT NULL,
    name       VARCHAR(100) NOT NULL,
    kind       VARCHAR(15)  NOT NULL,
    position   INTEGER      NOT NULL,
    active     BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT ux_hr_stage_code UNIQUE (tenant_id, code)
);

CREATE TABLE IF NOT EXISTS hr_candidates (
    id               UUID          PRIMARY KEY,
    tenant_id        UUID          NOT NULL,
    first_name       VARCHAR(100)  NOT NULL,
    last_name        VARCHAR(100)  NOT NULL,
    id_type          VARCHAR(10),
    id_number        VARCHAR(20),
    email            VARCHAR(200),
    phone            VARCHAR(30),
    source           VARCHAR(30)   NOT NULL,
    summary          TEXT,
    competencies     JSONB         NOT NULL,
    consent_at       TIMESTAMPTZ   NOT NULL,
    consent_version  VARCHAR(30)   NOT NULL,
    retention_until  DATE          NOT NULL,
    anonymized       BOOLEAN       NOT NULL DEFAULT FALSE,
    created_by       UUID          NOT NULL,
    version          BIGINT        NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_cand_id ON hr_candidates (tenant_id, id_number) WHERE id_number IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_hr_cand_retention ON hr_candidates (tenant_id, retention_until) WHERE NOT anonymized;

CREATE TABLE IF NOT EXISTS hr_candidate_documents (
    id            UUID          PRIMARY KEY,
    tenant_id     UUID          NOT NULL,
    candidate_id  UUID          NOT NULL REFERENCES hr_candidates(id),
    kind          VARCHAR(15)   NOT NULL,
    file_name     VARCHAR(255)  NOT NULL,
    content_type  VARCHAR(100)  NOT NULL,
    size_bytes    BIGINT        NOT NULL,
    sha256        CHAR(64)      NOT NULL,
    storage_key   VARCHAR(500)  NOT NULL,
    uploaded_by   UUID          NOT NULL,
    uploaded_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS ix_hr_cand_docs ON hr_candidate_documents (tenant_id, candidate_id);

CREATE TABLE IF NOT EXISTS hr_job_applications (
    id            UUID          PRIMARY KEY,
    tenant_id     UUID          NOT NULL,
    vacancy_id    UUID          NOT NULL REFERENCES hr_vacancies(id),
    candidate_id  UUID          NOT NULL REFERENCES hr_candidates(id),
    stage_id      UUID          NOT NULL REFERENCES hr_pipeline_stages(id),
    status        VARCHAR(10)   NOT NULL,
    source        VARCHAR(30)   NOT NULL,
    close_reason  TEXT,
    employee_id   UUID          REFERENCES employees(id),
    version       BIGINT        NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_app_status CHECK (status IN ('ACTIVE','HIRED','DISCARDED','WITHDRAWN')),
    CONSTRAINT ux_hr_app UNIQUE (tenant_id, vacancy_id, candidate_id)
);
CREATE INDEX IF NOT EXISTS ix_hr_app_cand ON hr_job_applications (tenant_id, candidate_id);

CREATE TABLE IF NOT EXISTS hr_application_events (
    id              UUID         PRIMARY KEY,
    tenant_id       UUID         NOT NULL,
    application_id  UUID         NOT NULL REFERENCES hr_job_applications(id),
    from_stage_id   UUID,
    to_stage_id     UUID         NOT NULL,
    action          VARCHAR(20)  NOT NULL,
    comment         TEXT,
    actor_id        UUID         NOT NULL,
    at              TIMESTAMPTZ  NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_hr_app_events ON hr_application_events (tenant_id, application_id, at);

CREATE TABLE IF NOT EXISTS hr_application_evaluations (
    id              UUID          PRIMARY KEY,
    tenant_id       UUID          NOT NULL,
    application_id  UUID          NOT NULL REFERENCES hr_job_applications(id),
    kind            VARCHAR(15)   NOT NULL,
    score           NUMERIC(5,2),
    criteria        JSONB         NOT NULL,
    comments        TEXT,
    justification   TEXT,
    evaluator_id    UUID          NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_hr_app_evals ON hr_application_evaluations (tenant_id, application_id);

CREATE TABLE IF NOT EXISTS hr_job_offers (
    id              UUID          PRIMARY KEY,
    tenant_id       UUID          NOT NULL,
    application_id  UUID          NOT NULL REFERENCES hr_job_applications(id),
    salary          NUMERIC(12,2) NOT NULL CHECK (salary > 0),
    start_date      DATE          NOT NULL,
    manager_id      UUID          REFERENCES employees(id),
    conditions      TEXT,
    status          VARCHAR(20)   NOT NULL,
    created_by      UUID          NOT NULL,
    decided_by      UUID,
    decided_at      TIMESTAMPTZ,
    comment         TEXT,
    version         BIGINT        NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_offer_status CHECK (status IN ('PENDING_APPROVAL','APPROVED','REJECTED','ACCEPTED','DECLINED','WITHDRAWN'))
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_offer_open ON hr_job_offers (application_id) WHERE status IN ('PENDING_APPROVAL','APPROVED','ACCEPTED');

-- ---------------- Desempeño (§4.7) ----------------
CREATE TABLE IF NOT EXISTS hr_review_cycles (
    id               UUID          PRIMARY KEY,
    tenant_id        UUID          NOT NULL,
    name             VARCHAR(150)  NOT NULL,
    model            VARCHAR(15)   NOT NULL,
    period_start     DATE          NOT NULL,
    period_end       DATE          NOT NULL,
    goal_weight_pct  INTEGER       NOT NULL CHECK (goal_weight_pct BETWEEN 0 AND 100),
    relation_weights JSONB         NOT NULL,
    min_group_size   INTEGER       NOT NULL CHECK (min_group_size BETWEEN 1 AND 20),
    low_below        INTEGER       NOT NULL CHECK (low_below BETWEEN 1 AND 100),
    high_from        INTEGER       NOT NULL CHECK (high_from BETWEEN 1 AND 100),
    competencies     JSONB         NOT NULL,
    status           VARCHAR(10)   NOT NULL,
    created_by       UUID          NOT NULL,
    version          BIGINT        NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_cycle_status CHECK (status IN ('DRAFT','OPEN','CLOSED')),
    CONSTRAINT ck_hr_cycle_dates CHECK (period_end >= period_start),
    CONSTRAINT ck_hr_cycle_thresholds CHECK (high_from > low_below)
);

CREATE TABLE IF NOT EXISTS hr_kpis (
    id              UUID           PRIMARY KEY,
    tenant_id       UUID           NOT NULL,
    position_id     UUID           NOT NULL REFERENCES hr_positions(id),
    code            VARCHAR(30)    NOT NULL,
    name            VARCHAR(150)   NOT NULL,
    unit            VARCHAR(30)    NOT NULL,
    default_target  NUMERIC(14,2),
    active          BOOLEAN        NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_hr_kpi UNIQUE (tenant_id, position_id, code)
);

CREATE TABLE IF NOT EXISTS hr_goals (
    id                UUID           PRIMARY KEY,
    tenant_id         UUID           NOT NULL,
    cycle_id          UUID           NOT NULL REFERENCES hr_review_cycles(id),
    scope             VARCHAR(10)    NOT NULL,
    employee_id       UUID           REFERENCES employees(id),
    org_unit_id       UUID           REFERENCES hr_org_units(id),
    aligned_to_goal_id UUID          REFERENCES hr_goals(id),
    kpi_id            UUID           REFERENCES hr_kpis(id),
    title             VARCHAR(200)   NOT NULL,
    description       TEXT,
    unit              VARCHAR(30)    NOT NULL,
    target            NUMERIC(14,2)  NOT NULL CHECK (target > 0),
    progress          NUMERIC(14,2)  NOT NULL DEFAULT 0 CHECK (progress >= 0),
    weight            INTEGER        NOT NULL CHECK (weight BETWEEN 0 AND 100),
    status            VARCHAR(10)    NOT NULL,
    created_by        UUID           NOT NULL,
    version           BIGINT         NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_goal_scope CHECK ((scope = 'EMPLOYEE' AND employee_id IS NOT NULL AND org_unit_id IS NULL)
                                    OR (scope = 'ORG_UNIT' AND org_unit_id IS NOT NULL AND employee_id IS NULL)),
    CONSTRAINT ck_hr_goal_status CHECK (status IN ('ACTIVE','ACHIEVED','MISSED','CANCELLED'))
);
CREATE INDEX IF NOT EXISTS ix_hr_goals_emp ON hr_goals (tenant_id, cycle_id, employee_id);

CREATE TABLE IF NOT EXISTS hr_performance_reviews (
    id                UUID           PRIMARY KEY,
    tenant_id         UUID           NOT NULL,
    cycle_id          UUID           NOT NULL REFERENCES hr_review_cycles(id),
    employee_id       UUID           NOT NULL REFERENCES employees(id),
    status            VARCHAR(15)    NOT NULL,
    suggested_score   NUMERIC(5,2),
    final_score       NUMERIC(5,2),
    potential         INTEGER        CHECK (potential BETWEEN 1 AND 3),
    calibration_note  TEXT,
    calibrated_by     UUID,
    calibrated_at     TIMESTAMPTZ,
    employee_comment  TEXT,
    acknowledged_at   TIMESTAMPTZ,
    version           BIGINT         NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_review_status CHECK (status IN ('OPEN','CALIBRATED','ACKNOWLEDGED')),
    CONSTRAINT ux_hr_review UNIQUE (tenant_id, cycle_id, employee_id)
);

CREATE TABLE IF NOT EXISTS hr_review_responses (
    id            UUID         PRIMARY KEY,
    tenant_id     UUID         NOT NULL,
    review_id     UUID         NOT NULL REFERENCES hr_performance_reviews(id),
    reviewer_id   UUID         NOT NULL REFERENCES employees(id),
    relation      VARCHAR(12)  NOT NULL,
    status        VARCHAR(10)  NOT NULL,
    ratings       JSONB        NOT NULL,
    comments      TEXT,
    submitted_at  TIMESTAMPTZ,
    CONSTRAINT ck_hr_resp_status CHECK (status IN ('PENDING','SUBMITTED')),
    CONSTRAINT ux_hr_resp UNIQUE (review_id, reviewer_id, relation)
);
CREATE INDEX IF NOT EXISTS ix_hr_resp_reviewer ON hr_review_responses (tenant_id, reviewer_id, status);

CREATE TABLE IF NOT EXISTS hr_improvement_plans (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    employee_id  UUID          NOT NULL REFERENCES employees(id),
    review_id    UUID          REFERENCES hr_performance_reviews(id),
    reason       TEXT          NOT NULL,
    start_date   DATE          NOT NULL,
    due_date     DATE          NOT NULL,
    status       VARCHAR(10)   NOT NULL,
    outcome      TEXT,
    created_by   UUID          NOT NULL,
    version      BIGINT        NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_plan_status CHECK (status IN ('ACTIVE','COMPLETED','CANCELLED')),
    CONSTRAINT ck_hr_plan_dates CHECK (due_date >= start_date)
);
CREATE INDEX IF NOT EXISTS ix_hr_plans_emp ON hr_improvement_plans (tenant_id, employee_id);

CREATE TABLE IF NOT EXISTS hr_improvement_actions (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    plan_id      UUID          NOT NULL REFERENCES hr_improvement_plans(id),
    description  TEXT          NOT NULL,
    due_date     DATE          NOT NULL,
    done_at      TIMESTAMPTZ,
    done_note    TEXT
);
CREATE INDEX IF NOT EXISTS ix_hr_plan_actions ON hr_improvement_actions (tenant_id, plan_id);

-- =====================================================================
-- Incremento 13: capacitación, carrera, sucesión y brechas (§4.7)
-- =====================================================================
CREATE TABLE IF NOT EXISTS hr_position_requirements (
    tenant_id      UUID          NOT NULL,
    position_id    UUID          NOT NULL REFERENCES hr_positions(id),
    competency     VARCHAR(120)  NOT NULL,
    required_level SMALLINT      NOT NULL CHECK (required_level BETWEEN 1 AND 5),
    critical       BOOLEAN       NOT NULL DEFAULT FALSE,
    PRIMARY KEY (tenant_id, position_id, competency)
);

CREATE TABLE IF NOT EXISTS hr_training_courses (
    id                     UUID          PRIMARY KEY,
    tenant_id              UUID          NOT NULL,
    code                   VARCHAR(30)   NOT NULL,
    name                   VARCHAR(150)  NOT NULL,
    description            TEXT,
    provider               VARCHAR(150),
    modality               VARCHAR(10)   NOT NULL,
    hours                  NUMERIC(7,2)  NOT NULL CHECK (hours > 0),
    competencies           JSONB         NOT NULL,
    certification_issuer   VARCHAR(150),
    certification_validity_months INTEGER,
    active                 BOOLEAN       NOT NULL DEFAULT TRUE,
    version                BIGINT        NOT NULL DEFAULT 0,
    created_at             TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_course_modality CHECK (modality IN ('IN_PERSON','VIRTUAL','BLENDED'))
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_course_code ON hr_training_courses (tenant_id, code);

CREATE TABLE IF NOT EXISTS hr_training_sessions (
    id                   UUID          PRIMARY KEY,
    tenant_id            UUID          NOT NULL,
    course_id            UUID          NOT NULL REFERENCES hr_training_courses(id),
    start_date           DATE          NOT NULL,
    end_date             DATE          NOT NULL,
    capacity             INTEGER       NOT NULL CHECK (capacity BETWEEN 1 AND 1000),
    location             VARCHAR(200),
    instructor           VARCHAR(150),
    cost_per_participant NUMERIC(12,2),
    min_attendance_pct   INTEGER       NOT NULL CHECK (min_attendance_pct BETWEEN 0 AND 100),
    passing_score        NUMERIC(5,2),
    status               VARCHAR(10)   NOT NULL,
    created_by           UUID          NOT NULL,
    version              BIGINT        NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_session_status CHECK (status IN ('PLANNED','COMPLETED','CANCELLED')),
    CONSTRAINT ck_hr_session_dates CHECK (end_date >= start_date)
);
CREATE INDEX IF NOT EXISTS ix_hr_sessions_course ON hr_training_sessions (tenant_id, course_id);

CREATE TABLE IF NOT EXISTS hr_training_enrollments (
    id               UUID          PRIMARY KEY,
    tenant_id        UUID          NOT NULL,
    session_id       UUID          NOT NULL REFERENCES hr_training_sessions(id),
    employee_id      UUID          NOT NULL REFERENCES employees(id),
    status           VARCHAR(10)   NOT NULL,
    reason           TEXT,
    requested_by     UUID          NOT NULL,
    decided_by       UUID,
    decision_comment TEXT,
    attendance_pct   INTEGER       CHECK (attendance_pct BETWEEN 0 AND 100),
    score            NUMERIC(5,2),
    certification_id UUID,
    version          BIGINT        NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_enrollment_status CHECK (status IN ('REQUESTED','ENROLLED','REJECTED','WITHDRAWN','PASSED','FAILED'))
);
CREATE INDEX IF NOT EXISTS ix_hr_enroll_session ON hr_training_enrollments (tenant_id, session_id);
CREATE INDEX IF NOT EXISTS ix_hr_enroll_employee ON hr_training_enrollments (tenant_id, employee_id);

CREATE TABLE IF NOT EXISTS hr_career_paths (
    id          UUID          PRIMARY KEY,
    tenant_id   UUID          NOT NULL,
    name        VARCHAR(150)  NOT NULL,
    description TEXT,
    steps       JSONB         NOT NULL,
    active      BOOLEAN       NOT NULL DEFAULT TRUE,
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS ix_hr_paths_tenant ON hr_career_paths (tenant_id);

CREATE TABLE IF NOT EXISTS hr_career_plans (
    id                 UUID          PRIMARY KEY,
    tenant_id          UUID          NOT NULL,
    employee_id        UUID          NOT NULL REFERENCES employees(id),
    path_id            UUID          NOT NULL REFERENCES hr_career_paths(id),
    target_position_id UUID          NOT NULL REFERENCES hr_positions(id),
    mentor_id          UUID          REFERENCES employees(id),
    target_date        DATE          NOT NULL,
    notes              TEXT,
    status             VARCHAR(10)   NOT NULL,
    outcome            TEXT,
    created_by         UUID          NOT NULL,
    version            BIGINT        NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_career_plan_status CHECK (status IN ('ACTIVE','ACHIEVED','CANCELLED'))
);
CREATE INDEX IF NOT EXISTS ix_hr_career_plans_emp ON hr_career_plans (tenant_id, employee_id);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_career_plan_active ON hr_career_plans (tenant_id, employee_id) WHERE status = 'ACTIVE';

CREATE TABLE IF NOT EXISTS hr_succession_plans (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    position_id  UUID          NOT NULL REFERENCES hr_positions(id),
    criticality  VARCHAR(10)   NOT NULL,
    vacancy_risk VARCHAR(10)   NOT NULL,
    notes        TEXT,
    status       VARCHAR(10)   NOT NULL,
    created_by   UUID          NOT NULL,
    version      BIGINT        NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_succession_status CHECK (status IN ('ACTIVE','CLOSED')),
    CONSTRAINT ck_hr_succession_levels CHECK (criticality IN ('LOW','MEDIUM','HIGH') AND vacancy_risk IN ('LOW','MEDIUM','HIGH'))
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_succession_active ON hr_succession_plans (tenant_id, position_id) WHERE status = 'ACTIVE';

CREATE TABLE IF NOT EXISTS hr_succession_candidates (
    id            UUID          PRIMARY KEY,
    tenant_id     UUID          NOT NULL,
    plan_id       UUID          NOT NULL REFERENCES hr_succession_plans(id),
    employee_id   UUID          NOT NULL REFERENCES employees(id),
    readiness     VARCHAR(20)   NOT NULL,
    justification TEXT          NOT NULL,
    nominated_by  UUID          NOT NULL,
    active        BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_successor_readiness CHECK (readiness IN ('READY_NOW','READY_1_2_YEARS','READY_3_PLUS_YEARS'))
);
CREATE INDEX IF NOT EXISTS ix_hr_successors_plan ON hr_succession_candidates (tenant_id, plan_id);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_successor_active ON hr_succession_candidates (tenant_id, plan_id, employee_id) WHERE active;

-- =====================================================================
-- Incremento 14: gestión institucional y relaciones laborales (§4.8)
-- =====================================================================
CREATE TABLE IF NOT EXISTS hr_publications (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    type           VARCHAR(15)   NOT NULL,
    code           VARCHAR(30)   NOT NULL,
    version_no     INTEGER       NOT NULL,
    title          VARCHAR(150)  NOT NULL,
    body           TEXT          NOT NULL,
    audience_kind  VARCHAR(10)   NOT NULL,
    audience_ids   JSONB         NOT NULL,
    requires_ack   BOOLEAN       NOT NULL,
    effective_date DATE          NOT NULL,
    status         VARCHAR(10)   NOT NULL,
    created_by     UUID          NOT NULL,
    published_by   UUID,
    published_at   TIMESTAMPTZ,
    version        BIGINT        NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_pub_type CHECK (type IN ('CIRCULAR','MEMO','ANNOUNCEMENT','POLICY','REGULATION','MANUAL','PROCEDURE')),
    CONSTRAINT ck_hr_pub_status CHECK (status IN ('DRAFT','PUBLISHED','ARCHIVED')),
    CONSTRAINT ck_hr_pub_audience CHECK (audience_kind IN ('ALL','ORG_UNITS','EMPLOYEES'))
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_pub_code_version ON hr_publications (tenant_id, code, version_no);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_pub_one_published ON hr_publications (tenant_id, code) WHERE status = 'PUBLISHED';
CREATE INDEX IF NOT EXISTS ix_hr_pub_status ON hr_publications (tenant_id, status);

CREATE TABLE IF NOT EXISTS hr_publication_acks (
    tenant_id       UUID         NOT NULL,
    publication_id  UUID         NOT NULL REFERENCES hr_publications(id),
    employee_id     UUID         NOT NULL REFERENCES employees(id),
    acknowledged_at TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (tenant_id, publication_id, employee_id)
);
CREATE INDEX IF NOT EXISTS ix_hr_pub_acks_emp ON hr_publication_acks (tenant_id, employee_id);

CREATE TABLE IF NOT EXISTS hr_committees (
    id         UUID          PRIMARY KEY,
    tenant_id  UUID          NOT NULL,
    name       VARCHAR(150)  NOT NULL,
    purpose    TEXT,
    members    JSONB         NOT NULL,
    active     BOOLEAN       NOT NULL DEFAULT TRUE,
    version    BIGINT        NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS ix_hr_committees_tenant ON hr_committees (tenant_id);

CREATE TABLE IF NOT EXISTS hr_meeting_minutes (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    committee_id UUID          REFERENCES hr_committees(id),
    title        VARCHAR(150)  NOT NULL,
    meeting_date DATE          NOT NULL,
    attendees    JSONB         NOT NULL,
    agenda       TEXT          NOT NULL,
    discussion   TEXT,
    agreements   JSONB         NOT NULL,
    status       VARCHAR(10)   NOT NULL,
    created_by   UUID          NOT NULL,
    approved_by  UUID,
    approved_at  TIMESTAMPTZ,
    version      BIGINT        NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_minutes_status CHECK (status IN ('DRAFT','APPROVED'))
);
CREATE INDEX IF NOT EXISTS ix_hr_minutes_committee ON hr_meeting_minutes (tenant_id, committee_id);

CREATE TABLE IF NOT EXISTS hr_request_types (
    id          UUID          PRIMARY KEY,
    tenant_id   UUID          NOT NULL,
    code        VARCHAR(30)   NOT NULL,
    name        VARCHAR(150)  NOT NULL,
    description TEXT,
    steps       JSONB         NOT NULL,
    active      BOOLEAN       NOT NULL DEFAULT TRUE,
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_request_type_code ON hr_request_types (tenant_id, code);

CREATE TABLE IF NOT EXISTS hr_institutional_requests (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    type_id      UUID          NOT NULL REFERENCES hr_request_types(id),
    employee_id  UUID          NOT NULL REFERENCES employees(id),
    subject      VARCHAR(150)  NOT NULL,
    detail       TEXT          NOT NULL,
    steps        JSONB         NOT NULL,
    current_step INTEGER       NOT NULL,
    decisions    JSONB         NOT NULL,
    status       VARCHAR(10)   NOT NULL,
    created_by   UUID          NOT NULL,
    version      BIGINT        NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_inst_req_status CHECK (status IN ('PENDING','APPROVED','REJECTED','CANCELLED'))
);
CREATE INDEX IF NOT EXISTS ix_hr_inst_req_emp ON hr_institutional_requests (tenant_id, employee_id);
CREATE INDEX IF NOT EXISTS ix_hr_inst_req_pending ON hr_institutional_requests (tenant_id) WHERE status = 'PENDING';

-- Denuncias: si son anónimas, reporter_employee_id es NULL y la clave de seguimiento solo se guarda como SHA-256.
CREATE TABLE IF NOT EXISTS hr_confidential_cases (
    id                   UUID          PRIMARY KEY,
    tenant_id            UUID          NOT NULL,
    tracking_code        VARCHAR(20)   NOT NULL,
    access_key_hash      CHAR(64)      NOT NULL,
    category             VARCHAR(30)   NOT NULL,
    description          TEXT          NOT NULL,
    anonymous            BOOLEAN       NOT NULL,
    reporter_employee_id UUID          REFERENCES employees(id),
    involved_employee_ids JSONB        NOT NULL,
    investigator_user_ids JSONB        NOT NULL,
    status               VARCHAR(15)   NOT NULL,
    resolution           TEXT,
    resolved_by          UUID,
    resolved_at          TIMESTAMPTZ,
    version              BIGINT        NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_case_status CHECK (status IN ('RECEIVED','INVESTIGATING','RESOLVED','DISMISSED')),
    CONSTRAINT ck_hr_case_anonymous CHECK (NOT anonymous OR reporter_employee_id IS NULL)
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_hr_case_tracking ON hr_confidential_cases (tenant_id, tracking_code);

-- Registro de actuaciones (append-only) de denuncias y procesos disciplinarios.
CREATE TABLE IF NOT EXISTS hr_case_entries (
    id                  UUID          PRIMARY KEY,
    tenant_id           UUID          NOT NULL,
    case_kind           VARCHAR(15)   NOT NULL,
    case_id             UUID          NOT NULL,
    kind                VARCHAR(25)   NOT NULL,
    text                TEXT          NOT NULL,
    author_id           UUID,
    visible_to_employee BOOLEAN       NOT NULL,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_case_entry_kind CHECK (case_kind IN ('CONFIDENTIAL','DISCIPLINARY'))
);
CREATE INDEX IF NOT EXISTS ix_hr_case_entries ON hr_case_entries (tenant_id, case_kind, case_id, created_at);

CREATE TABLE IF NOT EXISTS hr_disciplinary_cases (
    id                UUID          PRIMARY KEY,
    tenant_id         UUID          NOT NULL,
    employee_id       UUID          NOT NULL REFERENCES employees(id),
    facts             TEXT          NOT NULL,
    severity          VARCHAR(15)   NOT NULL,
    regulation_id     UUID          REFERENCES hr_publications(id),
    source_case_id    UUID          REFERENCES hr_confidential_cases(id),
    status            VARCHAR(20)   NOT NULL,
    opened_by         UUID          NOT NULL,
    notified_at       TIMESTAMPTZ,
    defense_deadline  DATE,
    defense           TEXT,
    defense_at        TIMESTAMPTZ,
    sanction          VARCHAR(25),
    resolution_reason TEXT,
    resolved_by       UUID,
    resolved_at       TIMESTAMPTZ,
    appeal_deadline   DATE,
    appeal            TEXT,
    appeal_decision   TEXT,
    appeal_upheld     BOOLEAN,
    appeal_decided_by UUID,
    version           BIGINT        NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_disc_status CHECK (status IN ('OPENED','NOTIFIED','DEFENSE_SUBMITTED','RESOLVED','APPEALED','CLOSED','CANCELLED')),
    CONSTRAINT ck_hr_disc_severity CHECK (severity IN ('MINOR','SERIOUS','VERY_SERIOUS')),
    CONSTRAINT ck_hr_disc_segregation CHECK (resolved_by IS NULL OR resolved_by <> opened_by)
);
CREATE INDEX IF NOT EXISTS ix_hr_disc_employee ON hr_disciplinary_cases (tenant_id, employee_id);

CREATE TABLE IF NOT EXISTS hr_climate_surveys (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    title          VARCHAR(150)  NOT NULL,
    description    TEXT,
    questions      JSONB         NOT NULL,
    org_unit_ids   JSONB         NOT NULL,
    min_group_size INTEGER       NOT NULL CHECK (min_group_size BETWEEN 3 AND 50),
    status         VARCHAR(10)   NOT NULL,
    created_by     UUID          NOT NULL,
    version        BIGINT        NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_survey_status CHECK (status IN ('DRAFT','OPEN','CLOSED'))
);

-- Participación y respuestas separadas y sin vínculo (anonimato): la respuesta no guarda colaborador ni hora.
CREATE TABLE IF NOT EXISTS hr_survey_participation (
    tenant_id   UUID  NOT NULL,
    survey_id   UUID  NOT NULL REFERENCES hr_climate_surveys(id),
    employee_id UUID  NOT NULL REFERENCES employees(id),
    PRIMARY KEY (tenant_id, survey_id, employee_id)
);
CREATE TABLE IF NOT EXISTS hr_survey_answers (
    id          UUID   PRIMARY KEY,
    tenant_id   UUID   NOT NULL,
    survey_id   UUID   NOT NULL REFERENCES hr_climate_surveys(id),
    org_unit_id UUID,
    answers     JSONB  NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_hr_survey_answers ON hr_survey_answers (tenant_id, survey_id);

CREATE TABLE IF NOT EXISTS hr_recognitions (
    id               UUID          PRIMARY KEY,
    tenant_id        UUID          NOT NULL,
    from_employee_id UUID          NOT NULL REFERENCES employees(id),
    to_employee_id   UUID          NOT NULL REFERENCES employees(id),
    category         VARCHAR(60)   NOT NULL,
    message          TEXT          NOT NULL,
    is_public        BOOLEAN       NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_recognition_self CHECK (from_employee_id <> to_employee_id)
);
CREATE INDEX IF NOT EXISTS ix_hr_recognitions_to ON hr_recognitions (tenant_id, to_employee_id, created_at DESC);

CREATE TABLE IF NOT EXISTS hr_events (
    id          UUID          PRIMARY KEY,
    tenant_id   UUID          NOT NULL,
    kind        VARCHAR(15)   NOT NULL,
    title       VARCHAR(150)  NOT NULL,
    description TEXT,
    starts_at   TIMESTAMPTZ   NOT NULL,
    ends_at     TIMESTAMPTZ   NOT NULL,
    location    VARCHAR(200),
    capacity    INTEGER,
    status      VARCHAR(10)   NOT NULL,
    created_by  UUID          NOT NULL,
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_event_status CHECK (status IN ('SCHEDULED','CANCELLED','HELD')),
    CONSTRAINT ck_hr_event_dates CHECK (ends_at > starts_at)
);
CREATE INDEX IF NOT EXISTS ix_hr_events_time ON hr_events (tenant_id, starts_at);

CREATE TABLE IF NOT EXISTS hr_event_registrations (
    tenant_id     UUID         NOT NULL,
    event_id      UUID         NOT NULL REFERENCES hr_events(id),
    employee_id   UUID         NOT NULL REFERENCES employees(id),
    registered_at TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (tenant_id, event_id, employee_id)
);

-- ---------------- IA con supervisión humana (incremento 15) ----------------

CREATE TABLE IF NOT EXISTS hr_ai_policies (
    tenant_id              UUID           PRIMARY KEY,
    enabled                BOOLEAN        NOT NULL,
    features               JSONB          NOT NULL,
    model                  VARCHAR(100),
    monthly_token_limit    BIGINT         NOT NULL,
    user_daily_token_limit BIGINT         NOT NULL,
    input_cost_per_mtok    NUMERIC(12,4)  NOT NULL,
    output_cost_per_mtok   NUMERIC(12,4)  NOT NULL,
    updated_by             UUID           NOT NULL,
    version                BIGINT         NOT NULL DEFAULT 0,
    updated_at             TIMESTAMPTZ    NOT NULL,
    CONSTRAINT ck_hr_ai_limits CHECK (monthly_token_limit >= 0 AND user_daily_token_limit >= 0 AND user_daily_token_limit <= monthly_token_limit),
    CONSTRAINT ck_hr_ai_costs CHECK (input_cost_per_mtok >= 0 AND output_cost_per_mtok >= 0)
);

-- Traza append-only: huella SHA-256 del insumo, nunca el insumo ni la respuesta.
CREATE TABLE IF NOT EXISTS hr_ai_runs (
    id             UUID           PRIMARY KEY,
    tenant_id      UUID           NOT NULL,
    user_id        UUID           NOT NULL,
    feature        VARCHAR(20)    NOT NULL,
    prompt_version VARCHAR(40)    NOT NULL,
    provider       VARCHAR(40)    NOT NULL,
    model          VARCHAR(100),
    input_tokens   BIGINT         NOT NULL,
    output_tokens  BIGINT         NOT NULL,
    cost_usd       NUMERIC(14,6)  NOT NULL,
    status         VARCHAR(20)    NOT NULL,
    latency_ms     BIGINT         NOT NULL,
    subject_type   VARCHAR(20),
    subject_id     UUID,
    input_sha256   CHAR(64)       NOT NULL,
    error          VARCHAR(200),
    created_at     TIMESTAMPTZ    NOT NULL,
    CONSTRAINT ck_hr_ai_run_status CHECK (status IN ('SUCCEEDED','FAILED','REJECTED_OUTPUT')),
    CONSTRAINT ck_hr_ai_run_tokens CHECK (input_tokens >= 0 AND output_tokens >= 0)
);
CREATE INDEX IF NOT EXISTS ix_hr_ai_runs_tenant ON hr_ai_runs (tenant_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_hr_ai_runs_user ON hr_ai_runs (tenant_id, user_id, created_at);

CREATE TABLE IF NOT EXISTS hr_ai_suggestions (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    run_id         UUID          NOT NULL REFERENCES hr_ai_runs(id),
    feature        VARCHAR(20)   NOT NULL,
    subject_type   VARCHAR(20)   NOT NULL,
    subject_id     UUID          NOT NULL,
    input_sha256   CHAR(64)      NOT NULL,
    content        TEXT          NOT NULL,
    status         VARCHAR(20)   NOT NULL,
    requested_by   UUID          NOT NULL,
    reviewed_by    UUID,
    reviewed_at    TIMESTAMPTZ,
    review_note    VARCHAR(2000),
    final_content  TEXT,
    version        BIGINT        NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_hr_ai_sugg_status CHECK (status IN ('PENDING_REVIEW','ACCEPTED','EDITED','REJECTED')),
    CONSTRAINT ck_hr_ai_sugg_review CHECK ((status = 'PENDING_REVIEW') = (reviewed_by IS NULL))
);
CREATE INDEX IF NOT EXISTS ix_hr_ai_sugg_subject ON hr_ai_suggestions (tenant_id, subject_type, subject_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_hr_ai_sugg_pending ON hr_ai_suggestions (tenant_id, feature, subject_id, input_sha256) WHERE status = 'PENDING_REVIEW';

-- ---------------- Onboarding (incremento 16) ----------------

CREATE TABLE IF NOT EXISTS hr_onboarding_templates (
    id          UUID          PRIMARY KEY,
    tenant_id   UUID          NOT NULL,
    code        VARCHAR(30)   NOT NULL,
    name        VARCHAR(150)  NOT NULL,
    position_id UUID          REFERENCES hr_positions(id),
    items       JSONB         NOT NULL,
    active      BOOLEAN       NOT NULL DEFAULT TRUE,
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_hr_onb_tpl_code UNIQUE (tenant_id, code)
);

CREATE TABLE IF NOT EXISTS hr_onboarding_plans (
    id            UUID         PRIMARY KEY,
    tenant_id     UUID         NOT NULL,
    employee_id   UUID         NOT NULL REFERENCES employees(id),
    template_id   UUID         REFERENCES hr_onboarding_templates(id),
    start_date    DATE         NOT NULL,
    status        VARCHAR(10)  NOT NULL,
    started_by    UUID         NOT NULL,
    completed_at  TIMESTAMPTZ,
    cancel_reason VARCHAR(1000),
    version       BIGINT       NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_onb_plan_status CHECK (status IN ('ACTIVE','COMPLETED','CANCELLED'))
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_hr_onb_plan_active ON hr_onboarding_plans (tenant_id, employee_id) WHERE status = 'ACTIVE';
CREATE INDEX IF NOT EXISTS ix_hr_onb_plan_emp ON hr_onboarding_plans (tenant_id, employee_id, created_at DESC);

CREATE TABLE IF NOT EXISTS hr_onboarding_tasks (
    id          UUID          PRIMARY KEY,
    tenant_id   UUID          NOT NULL,
    plan_id     UUID          NOT NULL REFERENCES hr_onboarding_plans(id),
    employee_id UUID          NOT NULL REFERENCES employees(id),
    title       VARCHAR(150)  NOT NULL,
    description VARCHAR(1000),
    category    VARCHAR(15)   NOT NULL,
    assignee    VARCHAR(10)   NOT NULL,
    due_date    DATE          NOT NULL,
    done        BOOLEAN       NOT NULL DEFAULT FALSE,
    notes       VARCHAR(2000),
    done_by     UUID,
    done_at     TIMESTAMPTZ,
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_hr_onb_task_cat CHECK (category IN ('DOCUMENTS','ACCESS','EQUIPMENT','TRAINING','INDUCTION','OTHER')),
    CONSTRAINT ck_hr_onb_task_assignee CHECK (assignee IN ('HR','MANAGER','EMPLOYEE')),
    CONSTRAINT ck_hr_onb_task_done CHECK (done = (done_by IS NOT NULL))
);
CREATE INDEX IF NOT EXISTS ix_hr_onb_task_plan ON hr_onboarding_tasks (tenant_id, plan_id);
CREATE INDEX IF NOT EXISTS ix_hr_onb_task_due ON hr_onboarding_tasks (tenant_id, due_date) WHERE NOT done;
