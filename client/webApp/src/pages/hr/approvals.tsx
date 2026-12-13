import type { ColumnDef } from '@tanstack/react-table';
import { useMemo, useState } from 'react';
import { Field, FormDialog } from '@/components/shared/form-dialog';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { Actions, Muted } from '@/components/table/cells';
import { DataTable } from '@/components/table/datatable';
import { Button } from '@/components/ui/button';
import { Textarea } from '@/components/ui/textarea';
import { useApi } from '@/hooks/use-api';
import { api } from '@/lib/api';
import { date } from '@/lib/format';
import type { LeaveRequest, LeaveType } from '@/lib/hr-types';
import { unitLabel } from '@/pages/me/leave';

/** Bandeja de aprobación de ausencias. El backend valida que quien decide tenga LEAVE_APPROVE o sea el jefe directo. */
export default function Approvals() {
    const pending = useApi<LeaveRequest[]>('api/v1/hr/leave/approvals');
    const types = useApi<LeaveType[]>('api/v1/hr/leave/types');
    const [deciding, setDeciding] = useState<{ r: LeaveRequest; approve: boolean } | null>(null);
    const [comment, setComment] = useState('');
    const typeName = (id: string) => types.data?.find((t) => t.id === id)?.name ?? 'Ausencia';

    const columns = useMemo<ColumnDef<LeaveRequest>[]>(() => [
        { id: 't', header: 'Tipo', cell: ({ row }) => <span className="font-medium">{typeName(row.original.leaveTypeId)}</span> },
        { id: 'e', header: 'Colaborador', cell: ({ row }) => <Muted>{row.original.employeeId.slice(0, 8)}</Muted>, meta: { className: 'hidden md:table-cell' } },
        { id: 'p', header: 'Período', cell: ({ row }) => <Muted>{date(row.original.startDate)} → {date(row.original.endDate)}</Muted> },
        { id: 'q', header: 'Cantidad', cell: ({ row }) => <Muted>{row.original.quantity} {unitLabel(row.original.unit)}</Muted> },
        { id: 'r', header: 'Motivo', cell: ({ row }) => <Muted>{row.original.reason ?? '—'}</Muted>, meta: { className: 'hidden lg:table-cell' } },
        {
            id: 'a', header: '', cell: ({ row }) => (
                <Actions>
                    <Button size="sm" onClick={() => { setComment(''); setDeciding({ r: row.original, approve: true }); }}>Aprobar</Button>
                    <Button size="sm" variant="outline" onClick={() => { setComment(''); setDeciding({ r: row.original, approve: false }); }}>Rechazar</Button>
                </Actions>
            ),
        },
        // eslint-disable-next-line react-hooks/exhaustive-deps
    ], [types.data]);

    return (
        <>
            <PageHeader title="Aprobaciones" description="Solicitudes de ausencia pendientes" />
            <QueryState loading={pending.loading} error={pending.error} onRetry={pending.reload}>
                <DataTable columns={columns} data={pending.data ?? []} emptyState="No hay solicitudes pendientes" />
            </QueryState>
            <FormDialog open={!!deciding} onOpenChange={(o) => !o && setDeciding(null)}
                title={deciding?.approve ? 'Aprobar solicitud' : 'Rechazar solicitud'} submitLabel={deciding?.approve ? 'Aprobar' : 'Rechazar'}
                canSubmit={!!deciding && (deciding.approve || comment.trim() !== '')}
                onSubmit={async () => {
                    const { r, approve } = deciding!;
                    await api.post(`api/v1/hr/leave/requests/${r.id}/${approve ? 'approve' : 'reject'}`, { version: r.version, comment: comment.trim() || null });
                    await pending.reload();
                }}>
                <Field label={deciding?.approve ? 'Comentario (opcional)' : 'Motivo del rechazo'}>
                    <Textarea value={comment} onChange={(e) => setComment(e.target.value)} maxLength={500} />
                </Field>
            </FormDialog>
        </>
    );
}
