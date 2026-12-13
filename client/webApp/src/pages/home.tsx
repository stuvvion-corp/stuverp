import { useState } from 'react';
import { LogIn, LogOut } from 'lucide-react';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { StatusBadge } from '@/components/shared/status-badge';
import { Alert } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { useApi } from '@/hooks/use-api';
import { useSession } from '@/hooks/use-session';
import { api, errorMessage } from '@/lib/api';
import { date, dateTime, localDate, minutes, money } from '@/lib/format';
import type { DailyAttendance, Payslip, Punch, VacationBalance } from '@/lib/hr-types';

/** Autoservicio del colaborador: marcación, vacaciones, asistencia reciente y último rol de pagos. */
export default function Home() {
    const snap = useSession();
    const balance = useApi<VacationBalance>('api/v1/hr/leave/me/balance');
    const daily = useApi<DailyAttendance[]>('api/v1/hr/attendance/me/daily', { from: localDate(-6), to: localDate() });
    const payslips = useApi<Payslip[]>('api/v1/hr/payroll/me/payslips');
    const [punchMsg, setPunchMsg] = useState<{ ok: boolean; text: string } | null>(null);
    const [busy, setBusy] = useState(false);

    const punch = async (type: 'IN' | 'OUT') => {
        setBusy(true); setPunchMsg(null);
        try {
            const p = await api.post<Punch>('api/v1/hr/attendance/me/punch', { type });
            setPunchMsg({ ok: true, text: `Marcación de ${type === 'IN' ? 'entrada' : 'salida'} registrada: ${dateTime(p.at)}` });
            void daily.reload();
        } catch (e) {
            setPunchMsg({ ok: false, text: errorMessage(e) });
        } finally { setBusy(false); }
    };

    const latest = [...(payslips.data ?? [])].sort((a, b) => b.period.localeCompare(a.period))[0];

    return (
        <>
            <PageHeader title="Inicio" description={snap?.username ?? undefined} />
            <div className="grid gap-4 md:grid-cols-3">
                <Card>
                    <CardHeader><CardTitle>Marcación</CardTitle></CardHeader>
                    <CardContent className="space-y-3">
                        <div className="flex gap-2">
                            <Button disabled={busy} onClick={() => void punch('IN')}><LogIn />Entrada</Button>
                            <Button disabled={busy} variant="outline" onClick={() => void punch('OUT')}><LogOut />Salida</Button>
                        </div>
                        {punchMsg && <Alert variant={punchMsg.ok ? 'default' : 'destructive'}>{punchMsg.text}</Alert>}
                    </CardContent>
                </Card>
                <Card>
                    <CardHeader><CardTitle>Vacaciones</CardTitle></CardHeader>
                    <CardContent>
                        <QueryState loading={balance.loading} error={balance.error} onRetry={balance.reload}>
                            {balance.data && (
                                <dl className="grid grid-cols-2 gap-1 text-sm">
                                    <dt className="text-muted-foreground">Disponibles</dt><dd className="text-right font-semibold">{balance.data.available} días</dd>
                                    <dt className="text-muted-foreground">Pendientes</dt><dd className="text-right">{balance.data.pending} días</dd>
                                    <dt className="text-muted-foreground">Tomados</dt><dd className="text-right">{balance.data.taken} días</dd>
                                    <dt className="text-muted-foreground">Próxima acreditación</dt><dd className="text-right">{date(balance.data.nextAccrualOn)}</dd>
                                </dl>
                            )}
                        </QueryState>
                    </CardContent>
                </Card>
                <Card>
                    <CardHeader><CardTitle>Último rol de pagos</CardTitle></CardHeader>
                    <CardContent>
                        <QueryState loading={payslips.loading} error={payslips.error} onRetry={payslips.reload}>
                            {latest
                                ? <div className="text-sm"><p className="text-muted-foreground">{latest.period.slice(0, 7)}</p><p className="text-2xl font-semibold">{money(latest.line.net)}</p><p className="text-muted-foreground">Neto a recibir</p></div>
                                : <p className="text-sm text-muted-foreground">Aún no tienes roles aprobados.</p>}
                        </QueryState>
                    </CardContent>
                </Card>
            </div>
            <Card>
                <CardHeader><CardTitle>Asistencia de los últimos 7 días</CardTitle></CardHeader>
                <CardContent>
                    <QueryState loading={daily.loading} error={daily.error} onRetry={daily.reload}>
                        <ul className="divide-y text-sm">
                            {[...(daily.data ?? [])].sort((a, b) => b.date.localeCompare(a.date)).map((d) => (
                                <li key={d.date} className="flex items-center justify-between py-2">
                                    <span>{date(d.date)}{d.holiday ? ` · ${d.holiday}` : ''}</span>
                                    <span className="flex items-center gap-3 text-muted-foreground">
                                        {minutes(d.workedMinutes)}{d.lateMinutes > 0 && ` · atraso ${d.lateMinutes} min`}
                                        <StatusBadge value={d.status} />
                                    </span>
                                </li>
                            ))}
                        </ul>
                    </QueryState>
                </CardContent>
            </Card>
        </>
    );
}
