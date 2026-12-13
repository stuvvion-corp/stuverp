package org.stuvvion.erp.ui

import org.stuvvion.erp.features.hr.HrAccess
import org.stuvvion.erp.features.hr.HrPermission

/** Pistas de UI según permisos efectivos de RR. HH. (`GET /api/v1/hr/me/access`). El backend sigue siendo la autoridad. */
class Perms(private val access: HrAccess?) {
    private fun can(p: String) = access?.can(p) == true
    val employees get() = can(HrPermission.EMPLOYEE_READ)
    val employeesWrite get() = can(HrPermission.EMPLOYEE_WRITE)
    val org get() = can(HrPermission.ORG_READ)
    val orgWrite get() = can(HrPermission.ORG_WRITE)
    val leaveApprove get() = can(HrPermission.LEAVE_APPROVE)
    val payroll get() = can(HrPermission.PAYROLL_READ)
    val payrollWrite get() = can(HrPermission.PAYROLL_WRITE)
    val payrollApprove get() = can(HrPermission.PAYROLL_APPROVE)
}
