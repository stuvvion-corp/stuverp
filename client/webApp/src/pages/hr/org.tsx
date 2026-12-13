import type { ColumnDef } from '@tanstack/react-table';
import { Plus } from 'lucide-react';
import { useMemo, useState } from 'react';
import { Field, FormDialog } from '@/components/shared/form-dialog';
import { NativeSelect } from '@/components/shared/native-select';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { StatusBadge } from '@/components/shared/status-badge';
import { Muted } from '@/components/table/cells';
import { DataTable } from '@/components/table/datatable';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useApi } from '@/hooks/use-api';
import { usePermissions } from '@/hooks/use-permissions';
import { api } from '@/lib/api';
import type { CostCenter, OrgUnit, OrgUnitType, Position } from '@/lib/hr-types';

type Tab = 'units' | 'positions' | 'centers';
const UNIT_TYPES: Record<OrgUnitType, string> = {
    COMPANY: 'Empresa', BRANCH: 'Sucursal', ESTABLISHMENT: 'Establecimiento', DEPARTMENT: 'Departamento', AREA: 'Área', UNIT: 'Unidad',
};
const active = (a: boolean) => <StatusBadge value={a ? 'ACTIVE' : 'DISABLED'} />;

/** Estructura organizacional: unidades, cargos y centros de costo. */
export default function Org() {
    const p = usePermissions();
    const [tab, setTab] = useState<Tab>('units');
    const units = useApi<OrgUnit[]>('api/v1/hr/org/units', { includeInactive: true });
    const positions = useApi<Position[]>('api/v1/hr/org/positions', { includeInactive: true });
    const centers = useApi<CostCenter[]>('api/v1/hr/org/cost-centers', { includeInactive: true });
    const [open, setOpen] = useState(false);
    const [f, setF] = useState({ code: '', name: '', type: 'DEPARTMENT', parentId: '', orgUnitId: '', costCenterId: '', headcount: '1' });
    const unitName = (id?: string | null) => units.data?.find((u) => u.id === id)?.name ?? '—';

    const unitCols = useMemo<ColumnDef<OrgUnit>[]>(() => [
        { id: 'n', header: 'Unidad', cell: ({ row }) => <span className="font-medium">{row.original.name}</span> },
        { id: 'c', header: 'Código', cell: ({ row }) => <Muted>{row.original.code}</Muted> },
        { id: 't', header: 'Tipo', cell: ({ row }) => <Muted>{UNIT_TYPES[row.original.type] ?? row.original.type}</Muted> },
        { id: 'p', header: 'Depende de', cell: ({ row }) => <Muted>{unitName(row.original.parentId)}</Muted>, meta: { className: 'hidden md:table-cell' } },
        { id: 's', header: 'Estado', cell: ({ row }) => active(row.original.active) },
        // eslint-disable-next-line react-hooks/exhaustive-deps
    ], [units.data]);
    const positionCols = useMemo<ColumnDef<Position>[]>(() => [
        { id: 'n', header: 'Cargo', cell: ({ row }) => <span className="font-medium">{row.original.title}</span> },
        { id: 'c', header: 'Código', cell: ({ row }) => <Muted>{row.original.code}</Muted> },
        { id: 'u', header: 'Unidad', cell: ({ row }) => <Muted>{unitName(row.original.orgUnitId)}</Muted> },
        { id: 'h', header: 'Plazas', cell: ({ row }) => <Muted>{row.original.headcount}</Muted> },
        { id: 's', header: 'Estado', cell: ({ row }) => active(row.original.active) },
        // eslint-disable-next-line react-hooks/exhaustive-deps
    ], [units.data]);
    const centerCols = useMemo<ColumnDef<CostCenter>[]>(() => [
        { id: 'n', header: 'Centro de costo', cell: ({ row }) => <span className="font-medium">{row.original.name}</span> },
        { id: 'c', header: 'Código', cell: ({ row }) => <Muted>{row.original.code}</Muted> },
        { id: 's', header: 'Estado', cell: ({ row }) => active(row.original.active) },
    ], []);

    const canSubmit = !!f.code.trim() && !!f.name.trim() && (tab !== 'positions' || !!f.orgUnitId) && (tab !== 'positions' || Number(f.headcount) >= 1);
    const title = tab === 'units' ? 'Nueva unidad' : tab === 'positions' ? 'Nuevo cargo' : 'Nuevo centro de costo';

    return (
        <>
            <PageHeader title="Estructura" description="Unidades, cargos y centros de costo"
                actions={p.orgWrite && <Button onClick={() => { setF({ code: '', name: '', type: 'DEPARTMENT', parentId: '', orgUnitId: '', costCenterId: '', headcount: '1' }); setOpen(true); }}><Plus />{title}</Button>} />
            <Tabs value={tab} onValueChange={(v) => setTab(v as Tab)}>
                <TabsList>
                    <TabsTrigger value="units">Unidades</TabsTrigger>
                    <TabsTrigger value="positions">Cargos</TabsTrigger>
                    <TabsTrigger value="centers">Centros de costo</TabsTrigger>
                </TabsList>
            </Tabs>
            {tab === 'units' && <QueryState loading={units.loading} error={units.error} onRetry={units.reload}><DataTable columns={unitCols} data={units.data ?? []} emptyState="Sin unidades" /></QueryState>}
            {tab === 'positions' && <QueryState loading={positions.loading} error={positions.error} onRetry={positions.reload}><DataTable columns={positionCols} data={positions.data ?? []} emptyState="Sin cargos" /></QueryState>}
            {tab === 'centers' && <QueryState loading={centers.loading} error={centers.error} onRetry={centers.reload}><DataTable columns={centerCols} data={centers.data ?? []} emptyState="Sin centros de costo" /></QueryState>}
            <FormDialog open={open} onOpenChange={setOpen} title={title} submitLabel="Guardar" canSubmit={canSubmit}
                onSubmit={async () => {
                    if (tab === 'units') {
                        await api.post('api/v1/hr/org/units', { type: f.type, code: f.code.trim(), name: f.name.trim(), parentId: f.parentId || null, costCenterId: f.costCenterId || null });
                        await units.reload();
                    } else if (tab === 'positions') {
                        await api.post('api/v1/hr/org/positions', { orgUnitId: f.orgUnitId, code: f.code.trim(), title: f.name.trim(), headcount: Number(f.headcount) });
                        await positions.reload();
                    } else {
                        await api.post('api/v1/hr/org/cost-centers', { code: f.code.trim(), name: f.name.trim() });
                        await centers.reload();
                    }
                }}>
                <div className="grid grid-cols-2 gap-3">
                    <Field label="Código"><Input value={f.code} onChange={(e) => setF({ ...f, code: e.target.value })} maxLength={40} /></Field>
                    <Field label={tab === 'positions' ? 'Título' : 'Nombre'}><Input value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></Field>
                </div>
                {tab === 'units' && <>
                    <Field label="Tipo"><NativeSelect value={f.type} onChange={(e) => setF({ ...f, type: e.target.value })}>{Object.entries(UNIT_TYPES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
                    <Field label="Depende de"><NativeSelect value={f.parentId} onChange={(e) => setF({ ...f, parentId: e.target.value })}><option value="">Ninguna</option>{(units.data ?? []).filter((u) => u.active).map((u) => <option key={u.id} value={u.id}>{u.name}</option>)}</NativeSelect></Field>
                    <Field label="Centro de costo"><NativeSelect value={f.costCenterId} onChange={(e) => setF({ ...f, costCenterId: e.target.value })}><option value="">Ninguno</option>{(centers.data ?? []).filter((c) => c.active).map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}</NativeSelect></Field>
                </>}
                {tab === 'positions' && <div className="grid grid-cols-2 gap-3">
                    <Field label="Unidad"><NativeSelect value={f.orgUnitId} onChange={(e) => setF({ ...f, orgUnitId: e.target.value })}><option value="">Selecciona…</option>{(units.data ?? []).filter((u) => u.active).map((u) => <option key={u.id} value={u.id}>{u.name}</option>)}</NativeSelect></Field>
                    <Field label="Plazas"><Input type="number" min={1} value={f.headcount} onChange={(e) => setF({ ...f, headcount: e.target.value })} /></Field>
                </div>}
            </FormDialog>
        </>
    );
}
