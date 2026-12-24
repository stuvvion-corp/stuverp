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

-- =====================================================================
-- Bancos y conciliación. El número de cuenta NO se guarda completo: solo los últimos 4 dígitos (minimización de datos).
-- =====================================================================
CREATE TABLE IF NOT EXISTS bank_accounts (
    id              UUID          PRIMARY KEY,
    tenant_id       UUID          NOT NULL,
    name            VARCHAR(150)  NOT NULL,
    bank_name       VARCHAR(100)  NOT NULL,
    number_last4    VARCHAR(4)    NOT NULL,
    currency        CHAR(3)       NOT NULL DEFAULT 'USD',
    gl_account_id   UUID          NOT NULL REFERENCES gl_accounts (id),
    opening_balance NUMERIC(18,2) NOT NULL DEFAULT 0,
    opening_date    DATE          NOT NULL DEFAULT DATE '1900-01-01', -- saldo de apertura del banco a esta fecha; las partidas del libro hasta ella no se concilian
    active          BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_bank_gl_account UNIQUE (tenant_id, gl_account_id)
);

CREATE TABLE IF NOT EXISTS bank_statement_lines (
    id                UUID          PRIMARY KEY,
    tenant_id         UUID          NOT NULL,
    bank_account_id   UUID          NOT NULL REFERENCES bank_accounts (id),
    line_date         DATE          NOT NULL,
    description       VARCHAR(300)  NOT NULL,
    reference         VARCHAR(100),
    amount            NUMERIC(18,2) NOT NULL CHECK (amount <> 0),
    external_id       VARCHAR(64)   NOT NULL,
    status            VARCHAR(10)   NOT NULL DEFAULT 'UNMATCHED' CHECK (status IN ('UNMATCHED','MATCHED','IGNORED')),
    matched_gl_line_id UUID         REFERENCES gl_journal_lines (id),
    matched_by        UUID,
    matched_at        TIMESTAMPTZ,
    note              VARCHAR(300),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_bank_line_ext UNIQUE (tenant_id, bank_account_id, external_id),
    CONSTRAINT ck_bank_line_match CHECK ((status = 'MATCHED') = (matched_gl_line_id IS NOT NULL))
);
-- Una línea del libro mayor solo puede conciliarse con una línea de extracto.
CREATE UNIQUE INDEX IF NOT EXISTS ux_bank_line_gl ON bank_statement_lines (matched_gl_line_id) WHERE matched_gl_line_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_bank_lines_acct ON bank_statement_lines (tenant_id, bank_account_id, line_date);

-- =====================================================================
-- Inventario y bodegas. Costo promedio ponderado por (ítem, bodega). El kardex (inv_movements) es inmutable;
-- inv_stock es la proyección que se actualiza bajo bloqueo de fila dentro de la misma transacción del movimiento.
-- =====================================================================
CREATE TABLE IF NOT EXISTS inv_warehouses (
    id        UUID         PRIMARY KEY,
    tenant_id UUID         NOT NULL,
    code      VARCHAR(20)  NOT NULL,
    name      VARCHAR(150) NOT NULL,
    active    BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT ux_inv_wh_code UNIQUE (tenant_id, code)
);
CREATE TABLE IF NOT EXISTS inv_items (
    id        UUID          PRIMARY KEY,
    tenant_id UUID          NOT NULL,
    sku       VARCHAR(40)   NOT NULL,
    name      VARCHAR(200)  NOT NULL,
    unit      VARCHAR(10)   NOT NULL,
    min_stock NUMERIC(18,3) NOT NULL DEFAULT 0 CHECK (min_stock >= 0),
    active    BOOLEAN       NOT NULL DEFAULT TRUE,
    CONSTRAINT ux_inv_item_sku UNIQUE (tenant_id, sku)
);
CREATE TABLE IF NOT EXISTS inv_stock (
    tenant_id    UUID          NOT NULL,
    item_id      UUID          NOT NULL REFERENCES inv_items (id),
    warehouse_id UUID          NOT NULL REFERENCES inv_warehouses (id),
    quantity     NUMERIC(18,3) NOT NULL DEFAULT 0 CHECK (quantity >= 0),
    avg_cost     NUMERIC(18,4) NOT NULL DEFAULT 0 CHECK (avg_cost >= 0),
    PRIMARY KEY (item_id, warehouse_id)
);
CREATE TABLE IF NOT EXISTS inv_movements (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    number       BIGINT        NOT NULL,
    item_id      UUID          NOT NULL REFERENCES inv_items (id),
    warehouse_id UUID          NOT NULL REFERENCES inv_warehouses (id),
    type         VARCHAR(16)   NOT NULL CHECK (type IN ('RECEIPT','ISSUE','TRANSFER_OUT','TRANSFER_IN','ADJUST_IN','ADJUST_OUT')),
    quantity     NUMERIC(18,3) NOT NULL CHECK (quantity <> 0),   -- con signo: entrada (+), salida (−)
    unit_cost    NUMERIC(18,4) NOT NULL CHECK (unit_cost >= 0),
    total_cost   NUMERIC(18,2) NOT NULL,                          -- con signo
    move_date    DATE          NOT NULL,
    reference    VARCHAR(100),
    source       VARCHAR(30)   NOT NULL,
    source_ref   VARCHAR(100),
    transfer_id  UUID,
    created_by   UUID          NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_inv_mov_number UNIQUE (tenant_id, number),
    CONSTRAINT ux_inv_mov_source UNIQUE (tenant_id, source, source_ref)
);
CREATE INDEX IF NOT EXISTS ix_inv_mov_item ON inv_movements (tenant_id, item_id, warehouse_id, move_date, number);
CREATE TABLE IF NOT EXISTS inv_counters (tenant_id UUID PRIMARY KEY, last_number BIGINT NOT NULL);

-- =====================================================================
-- RBAC de los módulos financieros y de inventario (contabilidad, bancos, bodega). El OWNER de Management tiene todo;
-- el resto solo lo que le dan sus roles. Los permisos de cada rol viven en código (ErpRole).
-- =====================================================================
CREATE TABLE IF NOT EXISTS erp_role_grants (
    tenant_id  UUID        NOT NULL,
    user_id    UUID        NOT NULL,
    role_code  VARCHAR(30) NOT NULL,
    granted_by UUID        NOT NULL,
    granted_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (tenant_id, user_id, role_code)
);
CREATE INDEX IF NOT EXISTS ix_erp_grants_user ON erp_role_grants (tenant_id, user_id);

-- =====================================================================
-- Compras y cuentas por pagar. Toda tabla lleva tenant_id.
-- =====================================================================
CREATE TABLE IF NOT EXISTS pur_suppliers (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL,
    ruc          VARCHAR(13)  NOT NULL CHECK (ruc ~ '^[0-9]{13}$'),
    name         VARCHAR(200) NOT NULL,
    email        VARCHAR(200),
    payment_days INT          NOT NULL DEFAULT 30 CHECK (payment_days BETWEEN 0 AND 365),
    active       BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT ux_pur_supplier_ruc UNIQUE (tenant_id, ruc)
);
CREATE TABLE IF NOT EXISTS pur_orders (
    id              UUID          PRIMARY KEY,
    tenant_id       UUID          NOT NULL,
    number          BIGINT        NOT NULL,
    supplier_id     UUID          NOT NULL REFERENCES pur_suppliers (id),
    order_date      DATE          NOT NULL,
    status          VARCHAR(12)   NOT NULL CHECK (status IN ('DRAFT','APPROVED','PARTIAL','RECEIVED','CANCELLED')),
    created_by      UUID          NOT NULL,
    approved_by     UUID,
    billed_subtotal NUMERIC(18,2) NOT NULL DEFAULT 0,
    CONSTRAINT ux_pur_order_number UNIQUE (tenant_id, number),
    CONSTRAINT ck_pur_order_approval CHECK (approved_by IS NULL OR approved_by <> created_by)   -- separación de funciones también en BD
);
CREATE TABLE IF NOT EXISTS pur_order_lines (
    order_id     UUID          NOT NULL REFERENCES pur_orders (id),
    line_no      INT           NOT NULL,
    item_id      UUID          NOT NULL REFERENCES inv_items (id),
    quantity     NUMERIC(18,3) NOT NULL CHECK (quantity > 0),
    unit_cost    NUMERIC(18,4) NOT NULL CHECK (unit_cost >= 0),
    received_qty NUMERIC(18,3) NOT NULL DEFAULT 0,
    PRIMARY KEY (order_id, line_no),
    CONSTRAINT ck_pur_line_received CHECK (received_qty >= 0 AND received_qty <= quantity)
);
CREATE TABLE IF NOT EXISTS pur_receipts (
    id        UUID         PRIMARY KEY,
    tenant_id UUID         NOT NULL,
    order_id  UUID         NOT NULL REFERENCES pur_orders (id),
    ref       VARCHAR(60)  NOT NULL,
    CONSTRAINT ux_pur_receipt UNIQUE (tenant_id, order_id, ref)
);
CREATE TABLE IF NOT EXISTS pur_bills (
    id          UUID          PRIMARY KEY,
    tenant_id   UUID          NOT NULL,
    supplier_id UUID          NOT NULL REFERENCES pur_suppliers (id),
    order_id    UUID          REFERENCES pur_orders (id),
    number      VARCHAR(40)   NOT NULL,
    bill_date   DATE          NOT NULL,
    due_date    DATE          NOT NULL,
    subtotal    NUMERIC(18,2) NOT NULL CHECK (subtotal >= 0),
    tax         NUMERIC(18,2) NOT NULL CHECK (tax >= 0),
    paid        NUMERIC(18,2) NOT NULL DEFAULT 0,
    created_by  UUID          NOT NULL,
    CONSTRAINT ux_pur_bill UNIQUE (tenant_id, supplier_id, number),
    CONSTRAINT ck_pur_bill_paid CHECK (paid >= 0 AND paid <= subtotal + tax),
    CONSTRAINT ck_pur_bill_due CHECK (due_date >= bill_date)
);
CREATE TABLE IF NOT EXISTS pur_payments (
    id         UUID          PRIMARY KEY,
    tenant_id  UUID          NOT NULL,
    bill_id    UUID          NOT NULL REFERENCES pur_bills (id),
    amount     NUMERIC(18,2) NOT NULL CHECK (amount > 0),
    pay_date   DATE          NOT NULL,
    reference  VARCHAR(100),
    created_by UUID          NOT NULL
);
CREATE TABLE IF NOT EXISTS pur_counters (tenant_id UUID PRIMARY KEY, last_number BIGINT NOT NULL);

-- =====================================================================
-- Ventas y cuentas por cobrar. Toda tabla lleva tenant_id.
-- =====================================================================
CREATE TABLE IF NOT EXISTS ar_customers (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    id_type        VARCHAR(2)    NOT NULL CHECK (id_type IN ('04','05','06','07')),   -- RUC, cédula, pasaporte, consumidor final (tabla SRI)
    identification VARCHAR(20)   NOT NULL,
    name           VARCHAR(200)  NOT NULL,
    email          VARCHAR(200),
    credit_days    INT           NOT NULL DEFAULT 0 CHECK (credit_days BETWEEN 0 AND 365),
    credit_limit   NUMERIC(18,2) NOT NULL DEFAULT 0 CHECK (credit_limit >= 0),         -- 0 = sin límite
    active         BOOLEAN       NOT NULL DEFAULT TRUE,
    CONSTRAINT ux_ar_customer UNIQUE (tenant_id, identification)
);
CREATE TABLE IF NOT EXISTS ar_invoices (
    id          UUID          PRIMARY KEY,
    tenant_id   UUID          NOT NULL,
    customer_id UUID          NOT NULL REFERENCES ar_customers (id),
    number      VARCHAR(40)   NOT NULL,
    issue_date  DATE          NOT NULL,
    due_date    DATE          NOT NULL,
    subtotal    NUMERIC(18,2) NOT NULL CHECK (subtotal > 0),
    tax         NUMERIC(18,2) NOT NULL CHECK (tax >= 0),
    paid        NUMERIC(18,2) NOT NULL DEFAULT 0,
    source      VARCHAR(30)   NOT NULL DEFAULT 'MANUAL',
    source_ref  VARCHAR(100),                                                             -- p. ej. clave de acceso del comprobante autorizado
    created_by  UUID          NOT NULL,
    CONSTRAINT ux_ar_invoice UNIQUE (tenant_id, customer_id, number),
    CONSTRAINT ck_ar_invoice_paid CHECK (paid >= 0 AND paid <= subtotal + tax),
    CONSTRAINT ck_ar_invoice_due CHECK (due_date >= issue_date)
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_ar_invoice_source ON ar_invoices (tenant_id, source, source_ref) WHERE source_ref IS NOT NULL;
CREATE TABLE IF NOT EXISTS ar_receipts (
    id         UUID          PRIMARY KEY,
    tenant_id  UUID          NOT NULL,
    invoice_id UUID          NOT NULL REFERENCES ar_invoices (id),
    amount     NUMERIC(18,2) NOT NULL CHECK (amount > 0),
    receipt_date DATE        NOT NULL,
    reference  VARCHAR(100),
    created_by UUID          NOT NULL
);

-- =====================================================================
-- Activos fijos con depreciación en línea recta. Toda tabla lleva tenant_id.
-- =====================================================================
CREATE TABLE IF NOT EXISTS fa_assets (
    id              UUID          PRIMARY KEY,
    tenant_id       UUID          NOT NULL,
    code            VARCHAR(30)   NOT NULL,
    name            VARCHAR(200)  NOT NULL,
    asset_account   VARCHAR(20)   NOT NULL,                    -- cuenta contable del activo (p. ej. 1.2.1.02)
    in_service_date DATE          NOT NULL,
    cost            NUMERIC(18,2) NOT NULL CHECK (cost > 0),
    residual_value  NUMERIC(18,2) NOT NULL DEFAULT 0,
    life_months     INT           NOT NULL CHECK (life_months BETWEEN 1 AND 1200),
    accumulated     NUMERIC(18,2) NOT NULL DEFAULT 0,
    status          VARCHAR(10)   NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','DISPOSED')),
    created_by      UUID          NOT NULL,
    CONSTRAINT ux_fa_asset_code UNIQUE (tenant_id, code),
    CONSTRAINT ck_fa_residual CHECK (residual_value >= 0 AND residual_value < cost),
    CONSTRAINT ck_fa_accumulated CHECK (accumulated >= 0 AND accumulated <= cost - residual_value)
);
CREATE TABLE IF NOT EXISTS fa_depreciations (
    asset_id UUID          NOT NULL REFERENCES fa_assets (id),
    period   DATE          NOT NULL,                           -- primer día del mes depreciado
    tenant_id UUID         NOT NULL,
    amount   NUMERIC(18,2) NOT NULL CHECK (amount > 0),
    PRIMARY KEY (asset_id, period)                             -- una depreciación por activo y mes: la corrida es idempotente
);

-- =====================================================================
-- Presupuestos. Toda tabla lleva tenant_id.
-- =====================================================================
CREATE TABLE IF NOT EXISTS bud_budgets (
    id          UUID         PRIMARY KEY,
    tenant_id   UUID         NOT NULL,
    name        VARCHAR(150) NOT NULL,
    fiscal_year INT          NOT NULL CHECK (fiscal_year BETWEEN 2000 AND 2100),
    status      VARCHAR(10)  NOT NULL CHECK (status IN ('DRAFT','APPROVED')),
    created_by  UUID         NOT NULL,
    approved_by UUID,
    CONSTRAINT ux_bud_budget UNIQUE (tenant_id, fiscal_year, name),
    CONSTRAINT ck_bud_approval CHECK (approved_by IS NULL OR approved_by <> created_by),
    CONSTRAINT ck_bud_status CHECK ((status = 'APPROVED') = (approved_by IS NOT NULL))
);
CREATE TABLE IF NOT EXISTS bud_lines (
    budget_id    UUID          NOT NULL REFERENCES bud_budgets (id),
    account_code VARCHAR(20)   NOT NULL,
    month        INT           NOT NULL CHECK (month BETWEEN 1 AND 12),
    amount       NUMERIC(18,2) NOT NULL CHECK (amount >= 0),
    PRIMARY KEY (budget_id, account_code, month)
);

-- =====================================================================
-- Estructura corporativa: empresas legales (con matriz opcional para holdings) y sucursales. Toda tabla lleva tenant_id.
-- =====================================================================
CREATE TABLE IF NOT EXISTS org_legal_entities (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL,
    code         VARCHAR(20)  NOT NULL,
    legal_name   VARCHAR(200) NOT NULL,
    tax_id       VARCHAR(20)  NOT NULL,
    country_code CHAR(2)      NOT NULL,
    currency     CHAR(3)      NOT NULL,
    parent_id    UUID         REFERENCES org_legal_entities (id),
    active       BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT ux_org_entity_code UNIQUE (tenant_id, code),
    CONSTRAINT ux_org_entity_tax UNIQUE (tenant_id, country_code, tax_id),
    CONSTRAINT ck_org_entity_parent CHECK (parent_id IS NULL OR parent_id <> id)
);
CREATE TABLE IF NOT EXISTS org_branches (
    id              UUID         PRIMARY KEY,
    tenant_id       UUID         NOT NULL,
    legal_entity_id UUID         NOT NULL REFERENCES org_legal_entities (id),
    code            VARCHAR(20)  NOT NULL,
    name            VARCHAR(200) NOT NULL,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT ux_org_branch UNIQUE (legal_entity_id, code)
);

-- =====================================================================
-- Motor de aprobaciones: reglas por tipo de documento/monto/rol, solicitudes y sus pasos. Toda tabla lleva tenant_id.
-- =====================================================================
CREATE TABLE IF NOT EXISTS wf_rules (
    id            UUID          PRIMARY KEY,
    tenant_id     UUID          NOT NULL,
    document_type VARCHAR(40)   NOT NULL,
    step          INT           NOT NULL CHECK (step BETWEEN 1 AND 5),
    min_amount    NUMERIC(18,2) NOT NULL CHECK (min_amount >= 0),
    approver_role VARCHAR(30)   NOT NULL,
    CONSTRAINT ux_wf_rule UNIQUE (tenant_id, document_type, step)
);
CREATE TABLE IF NOT EXISTS wf_requests (
    id            UUID          PRIMARY KEY,
    tenant_id     UUID          NOT NULL,
    document_type VARCHAR(40)   NOT NULL,
    document_id   UUID          NOT NULL,
    amount        NUMERIC(18,2) NOT NULL CHECK (amount >= 0),
    description   VARCHAR(300)  NOT NULL,
    status        VARCHAR(10)   NOT NULL CHECK (status IN ('PENDING','APPROVED','REJECTED','CANCELLED')),
    requested_by  UUID          NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_wf_one_pending ON wf_requests (tenant_id, document_type, document_id) WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS ix_wf_requests_status ON wf_requests (tenant_id, status, created_at DESC);
CREATE TABLE IF NOT EXISTS wf_request_steps (
    request_id    UUID         NOT NULL REFERENCES wf_requests (id),
    step          INT          NOT NULL,
    approver_role VARCHAR(30)  NOT NULL,
    decision      VARCHAR(10)  NOT NULL CHECK (decision IN ('PENDING','APPROVED','REJECTED')),
    decided_by    UUID,
    comment       VARCHAR(500),
    decided_at    TIMESTAMPTZ,
    PRIMARY KEY (request_id, step),
    CONSTRAINT ck_wf_decided CHECK ((decision = 'PENDING') = (decided_by IS NULL))
);

-- =====================================================================
-- Bandeja de documentos: un registro por archivo procesado (sin guardar el contenido). Un archivo importado no se reimporta (índice parcial por hash).
-- =====================================================================
CREATE TABLE IF NOT EXISTS doc_inbox (
    id         UUID         PRIMARY KEY,
    tenant_id  UUID         NOT NULL,
    sha256     CHAR(64)     NOT NULL,
    file_name  VARCHAR(200) NOT NULL,
    kind       VARCHAR(20)  NOT NULL CHECK (kind IN ('SALES_INVOICE','PURCHASE_INVOICE','UNKNOWN')),
    status     VARCHAR(20)  NOT NULL CHECK (status IN ('IMPORTED','ALREADY_IMPORTED','DUPLICATE_FILE','NEEDS_REVIEW','FAILED')),
    detail     VARCHAR(300),
    created_by UUID         NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_doc_inbox_imported ON doc_inbox (tenant_id, sha256) WHERE status IN ('IMPORTED','ALREADY_IMPORTED');
CREATE INDEX IF NOT EXISTS ix_doc_inbox_recent ON doc_inbox (tenant_id, created_at DESC);

-- Amplía los tipos de la bandeja en bases ya creadas (repetible).
ALTER TABLE doc_inbox DROP CONSTRAINT IF EXISTS doc_inbox_kind_check;
ALTER TABLE doc_inbox ADD CONSTRAINT doc_inbox_kind_check CHECK (kind IN ('SALES_INVOICE','PURCHASE_INVOICE','CREDIT_NOTE','WITHHOLDING','UNKNOWN'));

-- =====================================================================
-- Notas de crédito y retenciones aplicadas a facturas de venta (AR) o de proveedor (AP). Una fila por comprobante y factura.
-- =====================================================================
CREATE TABLE IF NOT EXISTS tax_adjustments (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    kind           VARCHAR(12)   NOT NULL CHECK (kind IN ('CREDIT_NOTE','WITHHOLDING')),
    ar_invoice_id  UUID          REFERENCES ar_invoices (id),
    ap_bill_id     UUID          REFERENCES pur_bills (id),
    invoice_number VARCHAR(40)   NOT NULL,
    number         VARCHAR(40)   NOT NULL,
    access_key     CHAR(49)      NOT NULL,
    doc_date       DATE          NOT NULL,
    amount         NUMERIC(18,2) NOT NULL CHECK (amount >= 0),          -- base (nota de crédito) o renta retenida
    vat            NUMERIC(18,2) NOT NULL CHECK (vat >= 0),             -- IVA acreditado o retenido
    created_by     UUID          NOT NULL,
    CONSTRAINT ux_tax_adjustment UNIQUE (tenant_id, access_key, invoice_number),
    CONSTRAINT ck_tax_adjustment_target CHECK ((ar_invoice_id IS NULL) <> (ap_bill_id IS NULL)),
    CONSTRAINT ck_tax_adjustment_total CHECK (amount + vat > 0)
);
CREATE INDEX IF NOT EXISTS ix_tax_adjustment_date ON tax_adjustments (tenant_id, doc_date);

-- =====================================================================
-- Ventas: cotización → pedido → entrega → factura. Toda tabla lleva tenant_id (las líneas, por su pedido).
-- =====================================================================
CREATE TABLE IF NOT EXISTS so_orders (
    id          UUID        PRIMARY KEY,
    tenant_id   UUID        NOT NULL,
    number      BIGINT      NOT NULL,
    customer_id UUID        NOT NULL REFERENCES ar_customers (id),
    order_date  DATE        NOT NULL,
    valid_until DATE        NOT NULL,
    status      VARCHAR(12) NOT NULL CHECK (status IN ('QUOTE','CONFIRMED','PARTIAL','DELIVERED','CANCELLED')),
    created_by  UUID        NOT NULL,
    invoice_id  UUID        REFERENCES ar_invoices (id),
    CONSTRAINT ux_so_number UNIQUE (tenant_id, number),
    CONSTRAINT ux_so_invoice UNIQUE (invoice_id),
    CONSTRAINT ck_so_valid CHECK (valid_until >= order_date)
);
CREATE INDEX IF NOT EXISTS ix_so_status ON so_orders (tenant_id, status, number DESC);
CREATE TABLE IF NOT EXISTS so_lines (
    order_id      UUID          NOT NULL REFERENCES so_orders (id),
    line_no       INT           NOT NULL,
    item_id       UUID          NOT NULL REFERENCES inv_items (id),
    quantity      NUMERIC(18,3) NOT NULL CHECK (quantity > 0),
    unit_price    NUMERIC(18,4) NOT NULL CHECK (unit_price >= 0),
    discount_pct  NUMERIC(5,2)  NOT NULL CHECK (discount_pct BETWEEN 0 AND 100),
    vat_rate      NUMERIC(5,2)  NOT NULL CHECK (vat_rate BETWEEN 0 AND 100),
    delivered_qty NUMERIC(18,3) NOT NULL DEFAULT 0,
    PRIMARY KEY (order_id, line_no),
    CONSTRAINT ck_so_delivered CHECK (delivered_qty >= 0 AND delivered_qty <= quantity)
);
CREATE TABLE IF NOT EXISTS so_deliveries (
    id        UUID        PRIMARY KEY,
    tenant_id UUID        NOT NULL,
    order_id  UUID        NOT NULL REFERENCES so_orders (id),
    ref       VARCHAR(50) NOT NULL,
    CONSTRAINT ux_so_delivery UNIQUE (tenant_id, order_id, ref)
);
CREATE TABLE IF NOT EXISTS so_counters (tenant_id UUID PRIMARY KEY, last_number BIGINT NOT NULL);

-- =====================================================================
-- Producción: recetas, órdenes y reportes. Toda cabecera lleva tenant_id.
-- =====================================================================
CREATE TABLE IF NOT EXISTS mfg_boms (
    id         UUID          PRIMARY KEY,
    tenant_id  UUID          NOT NULL,
    name       VARCHAR(150)  NOT NULL,
    item_id    UUID          NOT NULL REFERENCES inv_items (id),
    output_qty NUMERIC(18,3) NOT NULL CHECK (output_qty > 0),
    active     BOOLEAN       NOT NULL DEFAULT TRUE,
    CONSTRAINT ux_mfg_bom_name UNIQUE (tenant_id, name)
);
CREATE TABLE IF NOT EXISTS mfg_bom_lines (
    bom_id    UUID          NOT NULL REFERENCES mfg_boms (id),
    item_id   UUID          NOT NULL REFERENCES inv_items (id),
    quantity  NUMERIC(18,3) NOT NULL CHECK (quantity > 0),
    scrap_pct NUMERIC(5,2)  NOT NULL DEFAULT 0 CHECK (scrap_pct BETWEEN 0 AND 100),
    PRIMARY KEY (bom_id, item_id)
);
CREATE TABLE IF NOT EXISTS mfg_orders (
    id         UUID          PRIMARY KEY,
    tenant_id  UUID          NOT NULL,
    number     BIGINT        NOT NULL,
    bom_id     UUID          NOT NULL REFERENCES mfg_boms (id),
    item_id    UUID          NOT NULL REFERENCES inv_items (id),
    quantity   NUMERIC(18,3) NOT NULL CHECK (quantity > 0),
    produced   NUMERIC(18,3) NOT NULL DEFAULT 0,
    due_date   DATE          NOT NULL,
    status     VARCHAR(20)   NOT NULL CHECK (status IN ('PLANNED','RELEASED','IN_PROGRESS','DONE','CANCELLED')),
    created_by UUID          NOT NULL,
    created_at TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_mfg_order_number UNIQUE (tenant_id, number),
    CONSTRAINT ck_mfg_produced CHECK (produced >= 0 AND produced <= quantity)
);
CREATE TABLE IF NOT EXISTS mfg_order_lines (
    order_id UUID          NOT NULL REFERENCES mfg_orders (id),
    item_id  UUID          NOT NULL REFERENCES inv_items (id),
    required NUMERIC(18,3) NOT NULL CHECK (required > 0),
    consumed NUMERIC(18,3) NOT NULL DEFAULT 0,
    PRIMARY KEY (order_id, item_id)
);
CREATE TABLE IF NOT EXISTS mfg_reports (
    id              UUID          PRIMARY KEY,
    tenant_id       UUID          NOT NULL,
    order_id        UUID          NOT NULL REFERENCES mfg_orders (id),
    ref             VARCHAR(20)   NOT NULL,
    quantity        NUMERIC(18,3) NOT NULL CHECK (quantity > 0),
    material_cost   NUMERIC(18,2) NOT NULL,
    conversion_cost NUMERIC(18,2) NOT NULL,
    unit_cost       NUMERIC(18,4) NOT NULL,
    report_date     DATE          NOT NULL,
    created_by      UUID          NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_mfg_report UNIQUE (tenant_id, order_id, ref)
);
CREATE TABLE IF NOT EXISTS mfg_counters (tenant_id UUID PRIMARY KEY, last_number BIGINT NOT NULL);

-- Requisiciones internas y cotizaciones de proveedores.
CREATE TABLE IF NOT EXISTS pur_requisition_counters (tenant_id UUID PRIMARY KEY, last_number BIGINT NOT NULL);
CREATE TABLE IF NOT EXISTS pur_requisitions (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL,
    number       BIGINT       NOT NULL,
    reason       VARCHAR(500) NOT NULL,
    needed_by    DATE,
    status       VARCHAR(10)  NOT NULL CHECK (status IN ('PENDING','APPROVED','REJECTED','AWARDED')),
    created_by   UUID         NOT NULL,
    decided_by   UUID,
    order_id     UUID         REFERENCES pur_orders (id),
    award_reason VARCHAR(500),
    CONSTRAINT ux_pur_requisition_number UNIQUE (tenant_id, number),
    CONSTRAINT ck_pur_requisition_decider CHECK (decided_by IS NULL OR decided_by <> created_by)
);
CREATE TABLE IF NOT EXISTS pur_requisition_lines (
    tenant_id      UUID          NOT NULL,
    requisition_id UUID          NOT NULL REFERENCES pur_requisitions (id),
    line_no        INT           NOT NULL,
    item_id        UUID          NOT NULL REFERENCES inv_items (id),
    quantity       NUMERIC(18,3) NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (requisition_id, line_no)
);
CREATE TABLE IF NOT EXISTS pur_quotes (
    id             UUID        PRIMARY KEY,
    tenant_id      UUID        NOT NULL,
    requisition_id UUID        NOT NULL REFERENCES pur_requisitions (id),
    supplier_id    UUID        NOT NULL REFERENCES pur_suppliers (id),
    reference      VARCHAR(60) NOT NULL,
    delivery_days  INT         NOT NULL,
    valid_until    DATE        NOT NULL,
    CONSTRAINT ux_pur_quote_supplier UNIQUE (requisition_id, supplier_id)
);
CREATE TABLE IF NOT EXISTS pur_quote_lines (
    tenant_id UUID          NOT NULL,
    quote_id  UUID          NOT NULL REFERENCES pur_quotes (id),
    line_no   INT           NOT NULL,
    unit_cost NUMERIC(18,4) NOT NULL CHECK (unit_cost >= 0),
    PRIMARY KEY (quote_id, line_no)
);

-- Lotes y números de serie (el costo sigue siendo promedio ponderado por ítem y bodega).
ALTER TABLE inv_items ADD COLUMN IF NOT EXISTS tracking VARCHAR(6) NOT NULL DEFAULT 'NONE' CHECK (tracking IN ('NONE','LOT','SERIAL'));
CREATE TABLE IF NOT EXISTS inv_lots (
    id        UUID        PRIMARY KEY,
    tenant_id UUID        NOT NULL,
    item_id   UUID        NOT NULL REFERENCES inv_items (id),
    code      VARCHAR(60) NOT NULL,
    expiry    DATE,
    CONSTRAINT ux_inv_lot UNIQUE (tenant_id, item_id, code)
);
CREATE TABLE IF NOT EXISTS inv_lot_stock (
    tenant_id    UUID          NOT NULL,
    lot_id       UUID          NOT NULL REFERENCES inv_lots (id),
    warehouse_id UUID          NOT NULL REFERENCES inv_warehouses (id),
    quantity     NUMERIC(18,3) NOT NULL CHECK (quantity >= 0),
    PRIMARY KEY (lot_id, warehouse_id)
);
CREATE TABLE IF NOT EXISTS inv_movement_lots (
    tenant_id   UUID          NOT NULL,
    movement_id UUID          NOT NULL REFERENCES inv_movements (id),
    lot_id      UUID          NOT NULL REFERENCES inv_lots (id),
    quantity    NUMERIC(18,3) NOT NULL CHECK (quantity <> 0),
    PRIMARY KEY (movement_id, lot_id)
);

-- CRM: embudo comercial y seguimiento.
CREATE TABLE IF NOT EXISTS crm_opportunities (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    title          VARCHAR(200)  NOT NULL,
    customer_id    UUID          REFERENCES ar_customers (id),
    contact_name   VARCHAR(150),
    contact_email  VARCHAR(150),
    contact_phone  VARCHAR(30),
    stage          VARCHAR(10)   NOT NULL CHECK (stage IN ('NEW','QUALIFIED','PROPOSAL','WON','LOST')),
    amount         NUMERIC(18,2) NOT NULL CHECK (amount >= 0),
    expected_close DATE,
    lost_reason    VARCHAR(300),
    order_id       UUID          REFERENCES so_orders (id),
    created_by     UUID          NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_crm_opportunities ON crm_opportunities (tenant_id, stage);
CREATE TABLE IF NOT EXISTS crm_activities (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    opportunity_id UUID          NOT NULL REFERENCES crm_opportunities (id),
    type           VARCHAR(10)   NOT NULL CHECK (type IN ('CALL','EMAIL','MEETING','TASK','NOTE')),
    note           VARCHAR(1000) NOT NULL,
    due_date       DATE,
    done_at        TIMESTAMPTZ,
    created_by     UUID          NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_crm_activities ON crm_activities (tenant_id, opportunity_id);

-- Proyectos: tareas y horas.
CREATE TABLE IF NOT EXISTS prj_projects (
    id             UUID          PRIMARY KEY,
    tenant_id      UUID          NOT NULL,
    code           VARCHAR(20)   NOT NULL,
    name           VARCHAR(200)  NOT NULL,
    customer_id    UUID          REFERENCES ar_customers (id),
    cost_center_id UUID,
    start_date     DATE          NOT NULL,
    end_date       DATE,
    budget         NUMERIC(18,2) NOT NULL CHECK (budget >= 0),
    hourly_cost    NUMERIC(18,2) NOT NULL CHECK (hourly_cost >= 0),
    status         VARCHAR(10)   NOT NULL CHECK (status IN ('PLANNED','ACTIVE','ON_HOLD','CLOSED')),
    created_by     UUID          NOT NULL,
    CONSTRAINT ux_prj_code UNIQUE (tenant_id, code)
);
CREATE TABLE IF NOT EXISTS prj_tasks (
    id              UUID         PRIMARY KEY,
    tenant_id       UUID         NOT NULL,
    project_id      UUID         NOT NULL REFERENCES prj_projects (id),
    title           VARCHAR(200) NOT NULL,
    due_date        DATE,
    estimated_hours NUMERIC(9,2) NOT NULL DEFAULT 0 CHECK (estimated_hours >= 0),
    status          VARCHAR(5)   NOT NULL CHECK (status IN ('TODO','DOING','DONE'))
);
CREATE TABLE IF NOT EXISTS prj_time (
    id        UUID         PRIMARY KEY,
    tenant_id UUID         NOT NULL,
    task_id   UUID         NOT NULL REFERENCES prj_tasks (id),
    user_id   UUID         NOT NULL,
    work_date DATE         NOT NULL,
    hours     NUMERIC(5,2) NOT NULL CHECK (hours > 0 AND hours <= 24),
    note      VARCHAR(300)
);
CREATE INDEX IF NOT EXISTS ix_prj_time_day ON prj_time (tenant_id, user_id, work_date);
CREATE INDEX IF NOT EXISTS ix_prj_time_task ON prj_time (task_id);

-- Mantenimiento.
CREATE TABLE IF NOT EXISTS mnt_counters (tenant_id UUID PRIMARY KEY, last_number BIGINT NOT NULL);
CREATE TABLE IF NOT EXISTS mnt_equipment (
    id        UUID         PRIMARY KEY,
    tenant_id UUID         NOT NULL,
    code      VARCHAR(20)  NOT NULL,
    name      VARCHAR(200) NOT NULL,
    location  VARCHAR(150),
    CONSTRAINT ux_mnt_equipment UNIQUE (tenant_id, code)
);
CREATE TABLE IF NOT EXISTS mnt_plans (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL,
    equipment_id UUID         NOT NULL REFERENCES mnt_equipment (id),
    title        VARCHAR(200) NOT NULL,
    every_days   INT          NOT NULL CHECK (every_days > 0),
    next_due     DATE         NOT NULL
);
CREATE TABLE IF NOT EXISTS mnt_work_orders (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    number       BIGINT        NOT NULL,
    equipment_id UUID          NOT NULL REFERENCES mnt_equipment (id),
    plan_id      UUID          REFERENCES mnt_plans (id),
    type         VARCHAR(10)   NOT NULL CHECK (type IN ('PREVENTIVE','CORRECTIVE')),
    description  VARCHAR(500)  NOT NULL,
    due_date     DATE          NOT NULL,
    status       VARCHAR(10)   NOT NULL CHECK (status IN ('OPEN','DONE','CANCELLED')),
    done_date    DATE,
    parts_cost   NUMERIC(18,2) NOT NULL DEFAULT 0,
    labor_cost   NUMERIC(18,2) NOT NULL DEFAULT 0,
    notes        VARCHAR(500),
    CONSTRAINT ux_mnt_order_number UNIQUE (tenant_id, number)
);

-- Calidad. Un lote con no conformidad queda bloqueado.
ALTER TABLE inv_lots ADD COLUMN IF NOT EXISTS blocked BOOLEAN NOT NULL DEFAULT FALSE;
CREATE TABLE IF NOT EXISTS qa_inspections (
    id           UUID          PRIMARY KEY,
    tenant_id    UUID          NOT NULL,
    item_id      UUID          NOT NULL REFERENCES inv_items (id),
    lot_id       UUID          REFERENCES inv_lots (id),
    reference    VARCHAR(100)  NOT NULL,
    quantity     NUMERIC(18,3) NOT NULL CHECK (quantity > 0),
    inspected_on DATE          NOT NULL,
    passed       BOOLEAN       NOT NULL,
    inspected_by UUID          NOT NULL
);
CREATE TABLE IF NOT EXISTS qa_checks (
    tenant_id     UUID         NOT NULL,
    inspection_id UUID         NOT NULL REFERENCES qa_inspections (id),
    line_no       INT          NOT NULL,
    name          VARCHAR(150) NOT NULL,
    passed        BOOLEAN      NOT NULL,
    note          VARCHAR(300),
    PRIMARY KEY (inspection_id, line_no)
);
CREATE TABLE IF NOT EXISTS qa_nonconformities (
    id                UUID          PRIMARY KEY,
    tenant_id         UUID          NOT NULL,
    inspection_id     UUID          NOT NULL REFERENCES qa_inspections (id),
    item_id           UUID          NOT NULL REFERENCES inv_items (id),
    lot_id            UUID          REFERENCES inv_lots (id),
    description       VARCHAR(1000) NOT NULL,
    status            VARCHAR(6)    NOT NULL CHECK (status IN ('OPEN','CLOSED')),
    corrective_action VARCHAR(1000),
    created_by        UUID          NOT NULL,
    closed_by         UUID,
    CONSTRAINT ck_qa_closer CHECK (closed_by IS NULL OR closed_by <> created_by)
);

-- Logística. Una entrega solo puede ir en un envío activo.
CREATE TABLE IF NOT EXISTS log_counters (tenant_id UUID PRIMARY KEY, last_number BIGINT NOT NULL);
CREATE TABLE IF NOT EXISTS log_carriers (
    id             UUID         PRIMARY KEY,
    tenant_id      UUID         NOT NULL,
    identification VARCHAR(20)  NOT NULL,
    name           VARCHAR(200) NOT NULL,
    CONSTRAINT ux_log_carrier UNIQUE (tenant_id, identification)
);
CREATE TABLE IF NOT EXISTS log_shipments (
    id              UUID          PRIMARY KEY,
    tenant_id       UUID          NOT NULL,
    number          BIGINT        NOT NULL,
    carrier_id      UUID          NOT NULL REFERENCES log_carriers (id),
    plate           VARCHAR(10),
    driver          VARCHAR(120),
    destination     VARCHAR(300)  NOT NULL,
    planned_date    DATE          NOT NULL,
    freight_cost    NUMERIC(18,2) NOT NULL CHECK (freight_cost >= 0),
    status          VARCHAR(10)   NOT NULL CHECK (status IN ('PLANNED','DISPATCHED','DELIVERED','FAILED','CANCELLED')),
    dispatched_date DATE,
    delivered_date  DATE,
    received_by     VARCHAR(120),
    note            VARCHAR(300),
    CONSTRAINT ux_log_shipment_number UNIQUE (tenant_id, number)
);
CREATE TABLE IF NOT EXISTS log_shipment_lines (
    tenant_id   UUID    NOT NULL,
    shipment_id UUID    NOT NULL REFERENCES log_shipments (id),
    delivery_id UUID    NOT NULL REFERENCES so_deliveries (id),
    active      BOOLEAN NOT NULL,
    PRIMARY KEY (shipment_id, delivery_id)
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_log_active_delivery ON log_shipment_lines (delivery_id) WHERE active;

-- Datos del ATS por factura de compra (lo que el libro no guarda).
CREATE TABLE IF NOT EXISTS tax_purchase_ats (
    bill_id   UUID PRIMARY KEY REFERENCES pur_bills (id),
    tenant_id UUID NOT NULL,
    data      TEXT NOT NULL
);
