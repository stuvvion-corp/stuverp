import { useEffect, useState, type ReactNode } from 'react';
import { Navigate } from 'react-router-dom';
import { Alert } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { AccessContext, usePermissions } from '@/hooks/use-permissions';
import { useSession } from '@/hooks/use-session';
import { t } from '@/i18n';
import AppLayout from '@/layouts/app-layout';
import { api, errorMessage } from '@/lib/api';
import type { HrAccess } from '@/lib/hr-types';

export function Splash() {
    return <div className="flex min-h-screen items-center justify-center text-sm text-muted-foreground">{t('loading')}</div>;
}

/** Sin sesión → /login. Con sesión carga los permisos de RR. HH. una vez y renderiza el layout. */
export function RequireAuth() {
    const snap = useSession();
    const [access, setAccess] = useState<HrAccess | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [attempt, setAttempt] = useState(0);
    const userId = snap?.status === 'SIGNED_IN' ? snap.userId : null;

    useEffect(() => {
        if (!userId) { setAccess(null); return; }
        let live = true;
        setError(null);
        api.get<HrAccess>('/api/v1/hr/me/access')
            .then((a) => { if (live) setAccess(a); })
            .catch((e) => { if (live) setError(errorMessage(e)); });
        return () => { live = false; };
    }, [userId, attempt]);

    if (!snap || snap.status === 'UNKNOWN' || snap.status === 'SIGNING_IN') return <Splash />;
    if (snap.status !== 'SIGNED_IN') return <Navigate to="/login" replace />;
    if (error) {
        return (
            <div className="mx-auto flex min-h-screen max-w-md flex-col justify-center gap-4 p-6">
                <Alert variant="destructive" role="alert">{error}</Alert>
                <Button variant="outline" onClick={() => setAttempt((n) => n + 1)}>Reintentar</Button>
            </div>
        );
    }
    if (!access) return <Splash />;
    return <AccessContext.Provider value={access}><AppLayout /></AccessContext.Provider>;
}

/** Oculta páginas según permisos (pista de UI; el backend responde 403 igualmente). */
export function Gate({ allow, children }: { allow: (p: ReturnType<typeof usePermissions>) => boolean; children: ReactNode }) {
    const p = usePermissions();
    if (!allow(p)) return <Alert variant="destructive">No tienes permisos para ver esta sección.</Alert>;
    return <>{children}</>;
}
