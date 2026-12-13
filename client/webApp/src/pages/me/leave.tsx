import type { ColumnDef } from '@tanstack/react-table';
import { Plus } from 'lucide-react';
import { useMemo, useState } from 'react';
import { ConfirmDialog } from '@/components/shared/confirm-dialog';
import { Field, FormDialog } from '@/components/shared/form-dialog';
import { NativeSelect } from '@/components/shared/native-select';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { StatusBadge } from '@/components/shared/status-badge';
import { Actions, Muted } from '@/components/table/cells';
import { DataTable } from '@/components/table/datatable';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import { useApi } from '@/hooks/use-api';
import { api } from '@/lib/api';
import { date, localDate } from '@/lib/format';
import type { LeaveRequest, LeaveType } from '@/lib/hr-types';

export const unitLabel = (u: string) => (u === 'HOURS' ? 'h' : 'días');

/** Mis solicitudes de permisos, licencias y vacaciones. */
export default function MyLeave() {
    const types = useApi<LeaveType[]>('api/v1/hr/leave/types');
    const requests = useApi<LeaveRequest[]>('api/v1/hr/leave/me/requests');
    const [open, setOpen] = useState(false);
    const [cancelling, setCancelling] = useState<LeaveRequest | null>(null);
    const [f, setF] = useState({ leaveTypeId: '', startDate: localDate(), endDate: localDate(), reason: '' });
    const typeName = (id: string) => types.data?.find((t) => t.id === id)?.name ?? 'Ausencia';
    const selected = types.data?.find((t) => t.id === f.leaveTypeId);

    const columns = useMemo<ColumnDef<LeaveRequest>[]>(() => [
        { id: 't', header: 'Tipo', cell: ({ row }) => <span className="font-medium">{typeName(row.original.leaveTypeId)}</span> },
        { id: 'p', header: 'Período', cell: ({ row }) => <Muted>{date(row.original.startDate)} → {date(row.original.endDate)}</Muted> },
        { id: 'q', header: 'Cantidad', cell: ({ row }) => <Muted>{row.original.quantity} {unitLabel(row.original.unit)}</Muted> },
        { id: 's', header: 'Estado', cell: ({ row }) => <StatusBadge value={row.original.status} /> },
        { id: 'c', header: 'Comentario', cell: ({ row }) => <Muted>{row.original.decisionComment ?? '—'}</Muted>, meta: { className: 'hidden md:table-cell' } },
        { id: 'a', header: '', cell: ({ row }) => row.original.status === 'PENDING' && <Actions><Button size="sm" variant="outline" onClick={() => setCancelling(row.original)}>Cancelar</Button></Actions> },
        // eslint-disable-next-line react-hooks/exhaustive-deps
    ], [types.data]);

    const valid = !!f.leaveTypeId && /^\d{4}-\d{2}-\d{2}$/.test(f.startDate) && /^\d{4}-\d{2}-\d{2}$/.test(f.endDate) && f.startDate <= f.endDate;

    return (
        <>
            <PageHeader title="Mis ausencias" description="Permisos, licencias y vacaciones"
                actions={<Button onClick={() => setOpen(true)} disabled={!types.data?.length}><Plus />Nueva solicitud</Button>} />
            <QueryState loading={requests.loading} error={requests.error} onRetry={requests.reload}>
                <DataTable columns={columns} data={[...(requests.data ?? [])].sort((a, b) => b.startDate.localeCompare(a.startDate))} emptyState="No tienes solicitudes" />
            </QueryState>
            <FormDialog open={open} onOpenChange={setOpen} title="Nueva solicitud" submitLabel="Enviar" canSubmit={valid}
                onSubmit={async () => {
                    await api.post('api/v1/hr/leave/me/requests', { leaveTypeId: f.leaveTypeId, startDate: f.startDate, endDate: f.endDate, reason: f.reason.trim() || null });
                    await requests.reload();
                }}>
                <Field label="Tipo de ausencia">
                    <NativeSelect value={f.leaveTypeId} onChange={(e) => setF({ ...f, leaveTypeId: e.target.value })}>
                        <option value="">Selecciona…</option>
                        {(types.data ?? []).filter((t) => t.active).map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}
                    </NativeSelect>
                </Field>
                <div className="grid grid-cols-2 gap-3">
                    <Field label="Desde"><Input type="date" value={f.startDate} onChange={(e) => setF({ ...f, startDate: e.target.value })} /></Field>
                    <Field label="Hasta"><Input type="date" value={f.endDate} onChange={(e) => setF({ ...f, endDate: e.target.value })} /></Field>
                </div>
                <Field label="Motivo (opcional)"><Textarea value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} maxLength={500} /></Field>
                {selected?.requiresDocument && <p className="text-sm text-muted-foreground">Este tipo requiere documento de respaldo; entrégalo a RR. HH.</p>}
            </FormDialog>
            <ConfirmDialog open={!!cancelling} onOpenChange={(o) => !o && setCancelling(null)} title="Cancelar solicitud"
                description={cancelling ? `¿Cancelar la solicitud del ${date(cancelling.startDate)}?` : ''} confirmLabel="Cancelar solicitud" destructive
                onConfirm={async () => { await api.post(`api/v1/hr/leave/requests/${cancelling!.id}/cancel`, { version: cancelling!.version }); await requests.reload(); }} />
        </>
    );
}
