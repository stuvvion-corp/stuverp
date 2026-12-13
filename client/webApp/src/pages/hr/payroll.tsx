import type { ColumnDef } from '@tanstack/react-table';
import { Calculator, ChevronLeft, ChevronRight } from 'lucide-react';
import { useMemo, useState } from 'react';
import { ConfirmDialog } from '@/components/shared/confirm-dialog';
import { Field, FormDialog } from '@/components/shared/form-dialog';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { StatusBadge } from '@/components/shared/status-badge';
import { Actions, Muted } from '@/components/table/cells';
import { DataTable } from '@/components/table/datatable';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { useApi } from '@/hooks/use-api';
import { usePermissions } from '@/hooks/use-permissions';
import { api } from '@/lib/api';
import { currentPeriod, money } from '@/lib/format';
import type { PayrollLine, PayrollRun } from '@/lib/hr-types';
import { PayrollLineDetail } from '@/pages/me/payslips';

/** Nómina: roles por año, cálculo (PAYROLL_WRITE), aprobación (PAYROLL_APPROVE) y detalle por colaborador. */
export default function Payroll() {
    const p = usePermissions();
    const thisYear = new Date().getFullYear();
    const [year, setYear] = useState(thisYear);
    const runs = useApi<PayrollRun[]>('api/v1/hr/payroll/runs', { year });
    const [opened, setOpened] = useState<PayrollRun | null>(null);
    const lines = useApi<PayrollLine[]>(opened ? `api/v1/hr/payroll/runs/${opened.id}/lines` : null);
    const [line, setLine] = useState<PayrollLine | null>(null);
    const [calc, setCalc] = useState(false);
    const [period, setPeriod] = useState(currentPeriod());
    const [approving, setApproving] = useState<PayrollRun | null>(null);

    const runCols = useMemo<ColumnDef<PayrollRun>[]>(() => [
        { id: 'p', header: 'Período', cell: ({ row }) => <button className="font-medium hover:underline" onClick={() => setOpened(row.original)}>{row.original.period.slice(0, 7)}</button> },
        { id: 'e', header: 'Colaboradores', cell: ({ row }) => <Muted>{row.original.employees}</Muted> },
        { id: 'g', header: 'Ingresos', cell: ({ row }) => <Muted>{money(row.original.totalGross)}</Muted>, meta: { className: 'hidden md:table-cell' } },
        { id: 'n', header: 'Neto', cell: ({ row }) => money(row.original.totalNet) },
        { id: 'c', header: 'Costo empleador', cell: ({ row }) => <Muted>{money(row.original.totalEmployer)}</Muted>, meta: { className: 'hidden lg:table-cell' } },
        { id: 's', header: 'Estado', cell: ({ row }) => <StatusBadge value={row.original.status} /> },
        {
            id: 'a', header: '', cell: ({ row }) => p.payrollApprove && row.original.status === 'CALCULATED'
                ? <Actions><Button size="sm" onClick={() => setApproving(row.original)}>Aprobar</Button></Actions> : null,
        },
    ], [p.payrollApprove]);
    const lineCols = useMemo<ColumnDef<PayrollLine>[]>(() => [
        { id: 'e', header: 'Colaborador', cell: ({ row }) => <button className="font-medium hover:underline" onClick={() => setLine(row.original)}>{row.original.employeeId.slice(0, 8)}</button> },
        { id: 'd', header: 'Días', cell: ({ row }) => <Muted>{row.original.daysPaid}</Muted> },
        { id: 'g', header: 'Ingresos', cell: ({ row }) => <Muted>{money(row.original.gross)}</Muted> },
        { id: 'n', header: 'Neto', cell: ({ row }) => money(row.original.net) },
        { id: 'w', header: 'Alertas', cell: ({ row }) => <Muted>{row.original.warnings.length || '—'}</Muted> },
    ], []);

    return (
        <>
            <PageHeader title="Nómina" description={`Roles de pago ${year}`}
                actions={<>
                    <Button variant="outline" size="icon" aria-label="Año anterior" onClick={() => { setYear(year - 1); setOpened(null); }}><ChevronLeft /></Button>
                    <Button variant="outline" size="icon" aria-label="Año siguiente" disabled={year >= thisYear} onClick={() => { setYear(year + 1); setOpened(null); }}><ChevronRight /></Button>
                    {p.payrollWrite && <Button onClick={() => { setPeriod(currentPeriod()); setCalc(true); }}><Calculator />Calcular rol</Button>}
                </>} />
            <QueryState loading={runs.loading} error={runs.error} onRetry={runs.reload}>
                <DataTable columns={runCols} data={[...(runs.data ?? [])].sort((a, b) => b.period.localeCompare(a.period))} emptyState={`Sin roles en ${year}`} />
            </QueryState>
            {opened && <>
                <h2 className="text-lg font-semibold">Rol {opened.period.slice(0, 7)}</h2>
                <QueryState loading={lines.loading} error={lines.error} onRetry={lines.reload}>
                    <DataTable columns={lineCols} data={lines.data ?? []} emptyState="Sin líneas" />
                </QueryState>
            </>}
            <Dialog open={!!line} onOpenChange={(o) => !o && setLine(null)}>
                <DialogContent><DialogHeader><DialogTitle>Detalle</DialogTitle></DialogHeader>{line && <PayrollLineDetail line={line} />}</DialogContent>
            </Dialog>
            <FormDialog open={calc} onOpenChange={setCalc} title="Calcular rol" description="Si el rol del período existe y no está aprobado, se recalcula."
                submitLabel="Calcular" canSubmit={/^\d{4}-\d{2}$/.test(period)}
                onSubmit={async () => { await api.postEmpty(`api/v1/hr/payroll/runs/${period}/calculate`); await runs.reload(); }}>
                <Field label="Período"><Input type="month" value={period} onChange={(e) => setPeriod(e.target.value)} /></Field>
            </FormDialog>
            <ConfirmDialog open={!!approving} onOpenChange={(o) => !o && setApproving(null)} title={`Aprobar rol ${approving?.period.slice(0, 7) ?? ''}`}
                description={`Un rol aprobado no se puede recalcular. Neto a pagar: ${money(approving?.totalNet)}.`} confirmLabel="Aprobar"
                onConfirm={async () => { await api.post(`api/v1/hr/payroll/runs/${approving!.id}/approve`, { version: approving!.version }); setOpened(null); await runs.reload(); }} />
        </>
    );
}
