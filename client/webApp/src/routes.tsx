import type { ReactNode } from 'react';
import { createBrowserRouter, Navigate } from 'react-router-dom';
import { Gate, RequireAuth } from '@/components/route-guards';
import type { usePermissions } from '@/hooks/use-permissions';
import SettingsLayout from '@/layouts/settings/layout';
import ForgotPassword from '@/pages/auth/forgot-password';
import Login from '@/pages/auth/login';
import ResetPassword from '@/pages/auth/reset-password';
import Home from '@/pages/home';
import Approvals from '@/pages/hr/approvals';
import Employees from '@/pages/hr/employees';
import Org from '@/pages/hr/org';
import Payroll from '@/pages/hr/payroll';
import MyLeave from '@/pages/me/leave';
import MyPayslips from '@/pages/me/payslips';
import AppearancePage from '@/pages/settings/appearance';

type Perms = ReturnType<typeof usePermissions>;
const crumbs = (...c: Array<[string, string]>) => ({ crumbs: c.map(([title, href]) => ({ title, href })) });
const gated = (allow: (p: Perms) => boolean, el: ReactNode) => <Gate allow={allow}>{el}</Gate>;

export const router = createBrowserRouter(
    [
        { path: '/login', element: <Login /> },
        { path: '/forgot-password', element: <ForgotPassword /> },
        { path: '/reset-password', element: <ResetPassword /> },
        {
            element: <RequireAuth />,
            children: [
                { path: '/', element: <Home />, handle: crumbs(['Inicio', '/']) },
                { path: '/me/leave', element: <MyLeave />, handle: crumbs(['Mis ausencias', '/me/leave']) },
                { path: '/me/payslips', element: <MyPayslips />, handle: crumbs(['Mis roles de pago', '/me/payslips']) },
                { path: '/hr/approvals', element: gated((p) => p.leaveApprove, <Approvals />), handle: crumbs(['Aprobaciones', '/hr/approvals']) },
                { path: '/hr/employees', element: gated((p) => p.employees, <Employees />), handle: crumbs(['Colaboradores', '/hr/employees']) },
                { path: '/hr/org', element: gated((p) => p.org, <Org />), handle: crumbs(['Estructura', '/hr/org']) },
                { path: '/hr/payroll', element: gated((p) => p.payroll, <Payroll />), handle: crumbs(['Nómina', '/hr/payroll']) },
                {
                    path: '/settings', element: <SettingsLayout />, handle: crumbs(['Ajustes', '/settings/appearance']),
                    children: [
                        { index: true, element: <Navigate to="appearance" replace /> },
                        { path: 'appearance', element: <AppearancePage /> },
                    ],
                },
                { path: '*', element: <p className="text-sm text-muted-foreground">Página no encontrada</p> },
            ],
        },
    ],
    { future: { v7_relativeSplatPath: true, v7_fetcherPersist: true, v7_normalizeFormMethod: true, v7_partialHydration: true, v7_skipActionErrorRevalidation: true } },
);
