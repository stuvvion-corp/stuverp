import type { ColumnDef } from '@tanstack/react-table';
import { Plus, Search } from 'lucide-react';
import { useMemo, useState } from 'react';
import { ConfirmDialog } from '@/components/shared/confirm-dialog';
import { Field, FormDialog } from '@/components/shared/form-dialog';
import { NativeSelect } from '@/components/shared/native-select';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { StatusBadge } from '@/components/shared/status-badge';
import { Actions, NameCell, Muted } from '@/components/table/cells';
import { DataTable } from '@/components/table/datatable';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { useApi } from '@/hooks/use-api';
import { usePermissions } from '@/hooks/use-permissions';
import { api } from '@/lib/api';
import { date, localDate, money } from '@/lib/format';
import type { Employee, Position } from '@/lib/hr-types';

const PAGE = 50;
const EMPTY_HIRE = { idType: 'CEDULA', idNumber: '', firstName: '', lastName: '', email: '', hireDate: localDate(), positionId: '', baseSalary: '' };

/** Expediente: búsqueda, cambio de estado e ingreso. La desvinculación (TERMINATED) la asigna el proceso de salida. */
export default function Employees() {
    const p = usePermissions();
    const [status, setStatus] = useState('ACTIVE');
    const [text, setText] = useState('');
    const [query, setQuery] = useState({ status: 'ACTIVE', search: '', offset: 0 });
    const list = useApi<Employee[]>('api/v1/hr/employees', { status: query.status, search: query.search, limit: PAGE, offset: query.offset });
    const positions = useApi<Position[]>(p.org ? 'api/v1/hr/org/positions' : null);
    const [hiring, setHiring] = useState(false);
    const [f, setF] = useState(EMPTY_HIRE);
    const [changing, setChanging] = useState<{ e: Employee; to: 'ACTIVE' | 'SUSPENDED' } | null>(null);
    const positionName = (id?: string | null) => positions.data?.find((x) => x.id === id)?.title ?? '—';

    const columns = useMemo<ColumnDef<Employee>[]>(() => [
        { id: 'n', header: 'Colaborador', cell: ({ row }) => <NameCell title={`${row.original.firstName} ${row.original.lastName}`} subtitle={row.original.email} /> },
        { id: 'i', header: 'Identificación', cell: ({ row }) => <Muted>{row.original.idNumber}</Muted> },
        { id: 'p', header: 'Cargo', cell: ({ row }) => <Muted>{positionName(row.original.positionId)}</Muted>, meta: { className: 'hidden md:table-cell' } },
        { id: 'h', header: 'Ingreso', cell: ({ row }) => <Muted>{date(row.original.hireDate)}</Muted>, meta: { className: 'hidden lg:table-cell' } },
        // El backend omite el sueldo (null) sin COMPENSATION_READ.
        { id: 'sal', header: 'Sueldo', cell: ({ row }) => <Muted>{row.original.baseSalary == null ? '—' : money(row.original.baseSalary)}</Muted>, meta: { className: 'hidden lg:table-cell' } },
        { id: 's', header: 'Estado', cell: ({ row }) => <StatusBadge value={row.original.status} /> },
        {
            id: 'a', header: '', cell: ({ row }) => {
                const e = row.original;
                if (!p.employeesWrite || e.status === 'TERMINATED') return null;
                const to = e.status === 'ACTIVE' ? 'SUSPENDED' : 'ACTIVE';
                return <Actions><Button size="sm" variant="outline" onClick={() => setChanging({ e, to })}>{to === 'SUSPENDED' ? 'Suspender' : 'Reactivar'}</Button></Actions>;
            },
        },
        // eslint-disable-next-line react-hooks/exhaustive-deps
    ], [positions.data, p.employeesWrite]);

    const validHire = f.idNumber.trim() && f.firstName.trim() && f.lastName.trim() && f.positionId && /^\d{4}-\d{2}-\d{2}$/.test(f.hireDate) && /^\d+(\.\d{1,2})?$/.test(f.baseSalary);

    return (
        <>
            <PageHeader title="Colaboradores" description="Expediente del personal"
                actions={p.employeesWrite && <Button onClick={() => { setF(EMPTY_HIRE); setHiring(true); }}><Plus />Nuevo ingreso</Button>} />
            <form className="flex flex-wrap gap-2" onSubmit={(e) => { e.preventDefault(); setQuery({ status, search: text.trim(), offset: 0 }); }}>
                <Input className="w-64" placeholder="Nombre o identificación" value={text} onChange={(e) => setText(e.target.value)} />
                <NativeSelect className="w-44" value={status} onChange={(e) => setStatus(e.target.value)} aria-label="Estado">
                    <option value="">Todos</option><option value="ACTIVE">Activos</option><option value="SUSPENDED">Suspendidos</option><option value="TERMINATED">Desvinculados</option>
                </NativeSelect>
                <Button type="submit" variant="outline"><Search />Buscar</Button>
            </form>
            <QueryState loading={list.loading} error={list.error} onRetry={list.reload}>
                <DataTable columns={columns} data={list.data ?? []} emptyState="Sin colaboradores para este filtro" />
                <div className="flex justify-end gap-2">
                    <Button variant="outline" size="sm" disabled={query.offset === 0} onClick={() => setQuery({ ...query, offset: Math.max(0, query.offset - PAGE) })}>Anterior</Button>
                    <Button variant="outline" size="sm" disabled={(list.data?.length ?? 0) < PAGE} onClick={() => setQuery({ ...query, offset: query.offset + PAGE })}>Siguiente</Button>
                </div>
            </QueryState>
            <FormDialog open={hiring} onOpenChange={setHiring} title="Nuevo ingreso" submitLabel="Registrar" canSubmit={!!validHire}
                onSubmit={async () => {
                    await api.post('api/v1/hr/employees', {
                        personal: { idType: f.idType, idNumber: f.idNumber.trim(), firstName: f.firstName.trim(), lastName: f.lastName.trim(), email: f.email.trim() || null },
                        hireDate: f.hireDate, positionId: f.positionId, baseSalary: f.baseSalary,
                    });
                    await list.reload();
                }}>
                <div className="grid grid-cols-2 gap-3">
                    <Field label="Tipo"><NativeSelect value={f.idType} onChange={(e) => setF({ ...f, idType: e.target.value })}><option value="CEDULA">Cédula</option><option value="PASSPORT">Pasaporte</option></NativeSelect></Field>
                    <Field label="Identificación"><Input value={f.idNumber} onChange={(e) => setF({ ...f, idNumber: e.target.value })} maxLength={20} /></Field>
                    <Field label="Nombres"><Input value={f.firstName} onChange={(e) => setF({ ...f, firstName: e.target.value })} /></Field>
                    <Field label="Apellidos"><Input value={f.lastName} onChange={(e) => setF({ ...f, lastName: e.target.value })} /></Field>
                </div>
                <Field label="Correo corporativo (opcional)"><Input type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></Field>
                <div className="grid grid-cols-2 gap-3">
                    <Field label="Fecha de ingreso"><Input type="date" value={f.hireDate} onChange={(e) => setF({ ...f, hireDate: e.target.value })} /></Field>
                    <Field label="Sueldo base (USD)"><Input inputMode="decimal" value={f.baseSalary} onChange={(e) => setF({ ...f, baseSalary: e.target.value.trim() })} /></Field>
                </div>
                <Field label="Cargo">
                    <NativeSelect value={f.positionId} onChange={(e) => setF({ ...f, positionId: e.target.value })}>
                        <option value="">Selecciona…</option>
                        {(positions.data ?? []).filter((x) => x.active).map((x) => <option key={x.id} value={x.id}>{x.code} · {x.title}</option>)}
                    </NativeSelect>
                </Field>
            </FormDialog>
            <ConfirmDialog open={!!changing} onOpenChange={(o) => !o && setChanging(null)} title="Cambiar estado" destructive={changing?.to === 'SUSPENDED'}
                description={changing ? `¿${changing.to === 'SUSPENDED' ? 'Suspender' : 'Reactivar'} a ${changing.e.firstName} ${changing.e.lastName}?` : ''}
                confirmLabel="Confirmar"
                onConfirm={async () => { await api.post(`api/v1/hr/employees/${changing!.e.id}/status`, { version: changing!.e.version, status: changing!.to }); await list.reload(); }} />
        </>
    );
}
