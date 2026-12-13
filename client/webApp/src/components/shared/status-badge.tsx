import { Badge } from '@/components/ui/badge';
import { cn } from '@/lib/utils';

type Tone = 'success' | 'warning' | 'danger' | 'muted' | 'neutral';
const TONE: Record<Tone, string> = {
    success: 'border-transparent bg-success/15 text-success',
    warning: 'border-transparent bg-warning/20 text-foreground',
    danger: 'border-transparent bg-destructive/10 text-destructive',
    muted: 'border-transparent bg-muted text-muted-foreground',
    neutral: 'border-border text-foreground',
};
const MAP: Record<string, [string, Tone]> = {
    TERMINATED: ['Desvinculado', 'muted'], CALCULATED: ['Calculado', 'warning'],
    PRESENT: ['Presente', 'success'], LATE: ['Atraso', 'warning'], ABSENT: ['Ausente', 'danger'], INCOMPLETE: ['Incompleto', 'warning'],
    HOLIDAY: ['Feriado', 'neutral'], REST_DAY: ['Descanso', 'muted'], NO_SCHEDULE: ['Sin jornada', 'muted'], ON_LEAVE: ['Permiso', 'neutral'],
    ACTIVE: ['Activo', 'success'], SUSPENDED: ['Suspendido', 'danger'], RETIRED: ['Retirada', 'muted'],
    TRIAL: ['Prueba', 'warning'], PAST_DUE: ['En mora', 'warning'], CANCELED: ['Cancelada', 'muted'],
    DRAFT: ['Borrador', 'muted'], PUBLISHED: ['Publicada', 'success'],
    ISSUED: ['Emitida', 'warning'], PAID: ['Pagada', 'success'], VOID: ['Anulada', 'danger'],
    SUCCESS: ['Éxito', 'success'], FAILURE: ['Fallo', 'danger'], DENIED: ['Denegado', 'danger'],
    PUBLIC: ['Pública', 'neutral'], PRIVATE: ['Privada', 'neutral'], OWNER: ['Propietario', 'neutral'], MEMBER: ['Miembro', 'neutral'],
    PENDING: ['Pendiente', 'warning'], APPROVED: ['Aprobada', 'success'], REJECTED: ['Rechazada', 'danger'], EXPIRED: ['Vencida', 'muted'],
    CONSUMED: ['Consumida', 'muted'], ENDED: ['Finalizada', 'muted'], REVOKED: ['Revocada', 'danger'],
    OPEN: ['Abierto', 'danger'], ACK: ['Reconocido', 'warning'], INVESTIGATING: ['Investigando', 'warning'], MITIGATED: ['Mitigado', 'neutral'],
    RESOLVED: ['Resuelto', 'success'], CLOSED: ['Cerrado', 'muted'],
    SEV1: ['SEV1', 'danger'], SEV2: ['SEV2', 'danger'], SEV3: ['SEV3', 'warning'], SEV4: ['SEV4', 'muted'],
    REQUESTED: ['Solicitada', 'warning'], PENDING_PAYMENT: ['Pago pendiente', 'warning'], DISABLED: ['Deshabilitada', 'muted'],
    SUCCEEDED: ['Exitoso', 'success'], FAILED: ['Fallido', 'danger'], CANCELLED: ['Cancelado', 'muted'], MANUAL_REQUIRED: ['Manual', 'warning'],
};

/** Valores desconocidos se muestran tal cual (el backend puede añadir estados). */
export function StatusBadge({ value }: { value: string }) {
    const [label, tone] = MAP[value] ?? [value, 'neutral' as Tone];
    return <Badge variant="outline" className={cn(TONE[tone])}>{label}</Badge>;
}