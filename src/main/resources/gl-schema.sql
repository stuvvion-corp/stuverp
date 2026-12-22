-- =====================================================================
-- Contabilidad general (libro mayor de partida doble) — esquema idempotente. Sin FK a tenants (lo define Management).
-- Los asientos y sus líneas son INMUTABLES: el código solo inserta; los errores se corrigen con asientos de reverso.
-- =====================================================================
CREATE TABLE IF NOT EXISTS gl_accounts (
    id         UUID         PRIMARY KEY,
    tenant_id  UUID         NOT NULL,
    code       VARCHAR(30)  NOT NULL,
    name       VARCHAR(200) NOT NULL,
    type       VARCHAR(12)  NOT NULL CHECK (type IN ('ASSET','LIABILITY','EQUITY','REVENUE','EXPENSE')),
    parent_id  UUID,
    level      INTEGER      NOT NULL CHECK (level BETWEEN 1 AND 8),
    postable   BOOLEAN      NOT NULL,
    active     BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_gl_accounts_code UNIQUE (tenant_id, code)
);
CREATE INDEX IF NOT EXISTS ix_gl_accounts_parent ON gl_accounts (tenant_id, parent_id);

CREATE TABLE IF NOT EXISTS gl_counters (
    tenant_id   UUID   PRIMARY KEY,
    last_number BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS gl_periods (
    tenant_id UUID        NOT NULL,
    year      INTEGER     NOT NULL,
    month     INTEGER     NOT NULL CHECK (month BETWEEN 1 AND 12),
    status    VARCHAR(8)  NOT NULL CHECK (status IN ('OPEN','CLOSED')),
    changed_by UUID       NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (tenant_id, year, month)
);

CREATE TABLE IF NOT EXISTS gl_journal_entries (
    id          UUID         PRIMARY KEY,
    tenant_id   UUID         NOT NULL,
    number      BIGINT       NOT NULL,
    entry_date  DATE         NOT NULL,
    description VARCHAR(500) NOT NULL,
    source      VARCHAR(30)  NOT NULL,
    source_ref  VARCHAR(100),
    reversal_of UUID,
    created_by  UUID         NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_gl_entry_number UNIQUE (tenant_id, number),
    CONSTRAINT ux_gl_entry_source UNIQUE (tenant_id, source, source_ref)
);
CREATE INDEX IF NOT EXISTS ix_gl_entries_date ON gl_journal_entries (tenant_id, entry_date, number);

CREATE TABLE IF NOT EXISTS gl_journal_lines (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    entry_id       UUID          NOT NULL REFERENCES gl_journal_entries (id),
    line_no        INTEGER       NOT NULL,
    account_id     UUID          NOT NULL REFERENCES gl_accounts (id),
    debit          NUMERIC(18,2) NOT NULL CHECK (debit >= 0),
    credit         NUMERIC(18,2) NOT NULL CHECK (credit >= 0),
    description    VARCHAR(300),
    cost_center_id UUID,
    CONSTRAINT ck_gl_line_one_side CHECK ((debit > 0 AND credit = 0) OR (credit > 0 AND debit = 0)),
    CONSTRAINT ux_gl_line UNIQUE (entry_id, line_no)
);
CREATE INDEX IF NOT EXISTS ix_gl_lines_account ON gl_journal_lines (tenant_id, account_id);
CREATE INDEX IF NOT EXISTS ix_gl_lines_entry ON gl_journal_lines (entry_id);
