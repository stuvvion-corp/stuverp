package org.stuvvion.stuverp.core.port.input.hr

import org.stuvvion.stuverp.core.model.hr.PayrollBreakdown
import java.math.BigDecimal
import java.util.UUID

interface ManagePayrollUseCase {
    suspend fun calculateNetPay(employeeId: UUID, tenantId: UUID, period: String): BigDecimal
    suspend fun calculatePayrollBreakdown(employeeId: UUID, tenantId: UUID, period: String): PayrollBreakdown
    suspend fun getRoleData(employeeId: UUID, tenantId: UUID): Map<String, Any>
}