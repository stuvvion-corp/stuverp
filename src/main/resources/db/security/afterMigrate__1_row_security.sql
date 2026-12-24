-- Aislamiento por organización en la base de datos (segunda barrera además del filtro tenant_id de cada consulta).
-- Las peticiones con organización bajan al rol erp_tenant, sujeto a las políticas. Los procesos sin organización
-- (arranque del esquema, volcado de métricas) siguen como dueño de las tablas. Idempotente.
DO $rls$
DECLARE
    t record;
    own constant text := 'tenant_id = (SELECT NULLIF(current_setting(''app.tenant_id'', true), '''')::uuid)';
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'erp_tenant') THEN
        CREATE ROLE erp_tenant NOLOGIN;
    END IF;
    -- Si un DBA ya concedió el rol, no se intenta de nuevo: sin CREATEROLE el GRANT falla y la aplicación no arrancaría.
    IF NOT pg_has_role(current_user, 'erp_tenant', 'USAGE') THEN
        EXECUTE format('GRANT erp_tenant TO %I', current_user);
    END IF;
    GRANT USAGE ON SCHEMA public TO erp_tenant;
    GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO erp_tenant;
    GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO erp_tenant;

    -- Toda tabla con columna tenant_id. Las filas sin organización (catálogos globales) se leen pero no se crean ni modifican.
    FOR t IN SELECT c.table_name, c.is_nullable FROM information_schema.columns c
             JOIN information_schema.tables x ON x.table_schema = c.table_schema AND x.table_name = c.table_name AND x.table_type = 'BASE TABLE'
             WHERE c.table_schema = 'public' AND c.column_name = 'tenant_id' AND c.data_type = 'uuid'
    LOOP
        CONTINUE WHEN EXISTS (SELECT 1 FROM pg_policies p WHERE p.schemaname = 'public' AND p.tablename = t.table_name AND p.policyname = 'tenant_isolation');
        EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY', t.table_name);
        EXECUTE format('CREATE POLICY tenant_isolation ON public.%I USING (%s) WITH CHECK (%s)', t.table_name,
                       CASE WHEN t.is_nullable = 'YES' THEN 'tenant_id IS NULL OR ' || own ELSE own END, own);
    END LOOP;

    -- Tablas de detalle sin tenant_id: heredan la visibilidad de su cabecera (la subconsulta ya pasa por la política de esta).
    FOR t IN SELECT * FROM (VALUES
        ('pur_order_lines', 'pur_orders', 'order_id'), ('so_lines', 'so_orders', 'order_id'), ('bud_lines', 'bud_budgets', 'budget_id'),
        ('wf_request_steps', 'wf_requests', 'request_id'), ('mfg_bom_lines', 'mfg_boms', 'bom_id'), ('mfg_order_lines', 'mfg_orders', 'order_id'),
        ('hr_work_schedule_days', 'hr_work_schedules', 'schedule_id')) AS d(child, parent, fk)
    LOOP
        CONTINUE WHEN EXISTS (SELECT 1 FROM pg_policies p WHERE p.schemaname = 'public' AND p.tablename = t.child AND p.policyname = 'tenant_isolation');
        EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY', t.child);
        EXECUTE format('CREATE POLICY tenant_isolation ON public.%I USING (EXISTS (SELECT 1 FROM public.%I h WHERE h.id = %I.%I))',
                       t.child, t.parent, t.child, t.fk);
    END LOOP;
END
$rls$
