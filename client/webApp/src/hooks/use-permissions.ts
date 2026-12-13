import { createContext, useContext } from 'react';
import type { HrAccess } from '@/lib/hr-types';

/** Permisos efectivos de RR. HH. (`GET /api/v1/hr/me/access`), cargados una vez por sesión en RequireAuth. */
export const AccessContext = createContext<HrAccess | null>(null);

/**
 * Pistas de UI. El backend es la autoridad: ocultar un botón nunca reemplaza la autorización del servidor.
 * El propietario de la organización (OWNER en Management) tiene todos los permisos.
 */
export function usePermissions() {
  const access = useContext(AccessContext);
  const can = (p: string) => !!access && (access.owner || access.permissions.includes(p));
  return {
    access,
    employees: can('EMPLOYEE_READ'),
    employeesWrite: can('EMPLOYEE_WRITE'),
    org: can('ORG_READ'),
    orgWrite: can('ORG_WRITE'),
    leaveApprove: can('LEAVE_APPROVE'),
    payroll: can('PAYROLL_READ'),
    payrollWrite: can('PAYROLL_WRITE'),
    payrollApprove: can('PAYROLL_APPROVE'),
    audit: can('AUDIT_READ'),
  };
}
