-- Entidad legal en documentos y asientos. La petición elige la entidad con la cabecera X-Legal-Entity
-- (ajuste app.legal_entity_id): solo se ven y escriben sus documentos. Sin cabecera la vista es consolidada.
-- Con una sola entidad se asigna sola; con dos o más, crear un documento exige elegirla. Idempotente.
CREATE OR REPLACE FUNCTION erp_assign_legal_entity() RETURNS trigger LANGUAGE plpgsql AS $f$
DECLARE
    n int;
BEGIN
    IF NEW.legal_entity_id IS NULL THEN
        NEW.legal_entity_id := NULLIF(current_setting('app.legal_entity_id', true), '')::uuid;
    END IF;
    IF NEW.legal_entity_id IS NULL THEN
        SELECT count(*) INTO n FROM org_legal_entities WHERE tenant_id = NEW.tenant_id;
        IF n > 1 THEN
            RAISE EXCEPTION 'Seleccione la entidad legal (cabecera X-Legal-Entity)' USING ERRCODE = '23514';
        END IF;
        SELECT id INTO NEW.legal_entity_id FROM org_legal_entities WHERE tenant_id = NEW.tenant_id;
    END IF;
    IF NEW.legal_entity_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM org_legal_entities WHERE id = NEW.legal_entity_id AND tenant_id = NEW.tenant_id AND active) THEN
        RAISE EXCEPTION 'La entidad legal no existe o está inactiva' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END
$f$;

-- Al crear la primera entidad, el historial sin asignar pasa a ella.
CREATE OR REPLACE FUNCTION erp_backfill_legal_entity() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $f$
DECLARE
    t record;
BEGIN
    IF (SELECT count(*) FROM org_legal_entities WHERE tenant_id = NEW.tenant_id) = 1 THEN
        FOR t IN SELECT table_name FROM information_schema.columns WHERE table_schema = 'public' AND column_name = 'legal_entity_id' AND table_name <> 'org_branches' LOOP
            EXECUTE format('UPDATE public.%I SET legal_entity_id = $1 WHERE tenant_id = $2 AND legal_entity_id IS NULL', t.table_name) USING NEW.id, NEW.tenant_id;
        END LOOP;
    END IF;
    RETURN NULL;
END
$f$;

DO $e$
DECLARE
    t text;
    chosen constant text := '(SELECT NULLIF(current_setting(''app.legal_entity_id'', true), '''')::uuid)';
BEGIN
    FOREACH t IN ARRAY ARRAY['gl_journal_entries', 'ar_invoices', 'ar_receipts', 'pur_orders', 'pur_receipts', 'pur_bills', 'pur_payments',
        'so_orders', 'so_deliveries', 'tax_adjustments', 'bank_accounts', 'fa_assets', 'fa_depreciations', 'bud_budgets', 'mfg_orders', 'pur_requisitions', 'crm_opportunities', 'prj_projects', 'mnt_equipment', 'mnt_work_orders', 'log_shipments']
    LOOP
        CONTINUE WHEN EXISTS (SELECT 1 FROM pg_policies WHERE schemaname = 'public' AND tablename = t AND policyname = 'legal_entity_scope');
        EXECUTE format('ALTER TABLE public.%I ADD COLUMN IF NOT EXISTS legal_entity_id uuid REFERENCES org_legal_entities (id)', t);
        -- Instalaciones que ya tenían una única entidad: su historial se le asigna al crear la columna.
        EXECUTE format('UPDATE public.%I d SET legal_entity_id = e.id FROM org_legal_entities e WHERE d.legal_entity_id IS NULL AND e.tenant_id = d.tenant_id '
                       || 'AND (SELECT count(*) FROM org_legal_entities o WHERE o.tenant_id = d.tenant_id) = 1', t);
        EXECUTE format('CREATE OR REPLACE TRIGGER legal_entity_assign BEFORE INSERT ON public.%I FOR EACH ROW EXECUTE FUNCTION erp_assign_legal_entity()', t);
        EXECUTE format('CREATE POLICY legal_entity_scope ON public.%I AS RESTRICTIVE USING (%s IS NULL OR legal_entity_id = %s)', t, chosen, chosen);
    END LOOP;
    CREATE OR REPLACE TRIGGER legal_entity_backfill AFTER INSERT ON org_legal_entities FOR EACH ROW EXECUTE FUNCTION erp_backfill_legal_entity();
END
$e$
