import type { ColumnDef } from '@tanstack/react-table';
import { useMemo, useState } from 'react';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { Muted } from '@/components/table/cells';
import { DataTable } from '@/components/table/datatable';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { useApi } from '@/hooks/use-api';
import { money } from '@/lib/format';
import type { PayrollLine, Payslip } from '@/lib/hr-types';

const KIND: Record<string, string> = { EARNING: 'Ingreso', DEDUCTION: 'Descuento', EMPLOYER: 'Aporte patronal', PROVISION: 'Provisión' };

/** Detalle de un rol: conceptos tal como los calcula el backend (códigos de concepto de nómina). */
export function PayrollLineDetail({ line }: { line: PayrollLine }) {
    return (
        <div className="space-y-3 text-sm">
            <dl className="grid grid-cols-2 gap-1">
                <dt className="text-muted-foreground">Días pagados</dt><dd className="text-right">{line.daysPaid}</dd>
                <dt className="text-muted-foreground">Ingresos</dt><dd className="text-right">{money(line.gross)}</dd>
                <dt className="text-muted-foreground">Descuentos</dt><dd className="text-right">{money(line.deductions)}</dd>
                <dt className="font-medium">Neto</dt><dd className="text-right font-semibold">{money(line.net)}</dd>
            </dl>
            <ul className="divide-y">
                {line.entries.map((e, i) => (
                    <li key={`${e.code}-${i}`} className="flex justify-between py-1">
                        <span>{e.code} <span className="text-muted-foreground">· {KIND[e.kind] ?? e.kind}</span></span>
                        <span>{money(e.amount)}</span>
                    </li>
                ))}
            </ul>
            {line.warnings.length > 0 && <ul className="list-disc pl-5 text-warning">{line.warnings.map((w) => <li key={w}>{w}</li>)}</ul>}
        </div>
    );
}

export default function MyPayslips() {
    const list = useApi<Payslip[]>('api/v1/hr/payroll/me/payslips');
    const [open, setOpen] = useState<Payslip | null>(null);
    const columns = useMemo<ColumnDef<Payslip>[]>(() => [
        { id: 'p', header: 'Período', cell: ({ row }) => <span className="font-medium">{row.original.period.slice(0, 7)}</span> },
        { id: 'g', header: 'Ingresos', cell: ({ row }) => <Muted>{money(row.original.line.gross)}</Muted> },
        { id: 'd', header: 'Descuentos', cell: ({ row }) => <Muted>{money(row.original.line.deductions)}</Muted>, meta: { className: 'hidden md:table-cell' } },
        { id: 'n', header: 'Neto', cell: ({ row }) => money(row.original.line.net) },
        { id: 'a', header: '', cell: ({ row }) => <Button size="sm" variant="outline" onClick={() => setOpen(row.original)}>Ver detalle</Button> },
    ], []);
    return (
        <>
            <PageHeader title="Mis roles de pago" description="Roles aprobados" />
            <QueryState loading={list.loading} error={list.error} onRetry={list.reload}>
                <DataTable columns={columns} data={[...(list.data ?? [])].sort((a, b) => b.period.localeCompare(a.period))} emptyState="Aún no tienes roles aprobados" />
            </QueryState>
            <Dialog open={!!open} onOpenChange={(o) => !o && setOpen(null)}>
                <DialogContent>
                    <DialogHeader><DialogTitle>Rol {open?.period.slice(0, 7)}</DialogTitle></DialogHeader>
                    {open && <PayrollLineDetail line={open.line} />}
                </DialogContent>
            </Dialog>
        </>
    );
}
