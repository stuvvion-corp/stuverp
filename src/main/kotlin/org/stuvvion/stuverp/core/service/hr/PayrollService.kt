package org.stuvvion.stuverp.core.service.hr

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.PayrollBreakdown
import org.stuvvion.stuverp.core.model.hr.PayrollContext
import org.stuvvion.stuverp.core.port.input.hr.ManagePayrollUseCase
import org.stuvvion.stuverp.core.port.output.hr.EmployeeRepositoryPort
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollCalculatorRegistry
import java.math.BigDecimal
import java.util.UUID

@Service
class PayrollService(
    private val employeeRepo: EmployeeRepositoryPort,
    private val calculatorRegistry: PayrollCalculatorRegistry
) : ManagePayrollUseCase {

    override suspend fun calculateNetPay(employeeId: UUID, tenantId: UUID, period: String): BigDecimal =
        calculatePayrollBreakdown(employeeId, tenantId, period).netPay

    override suspend fun calculatePayrollBreakdown(employeeId: UUID, tenantId: UUID, period: String): PayrollBreakdown {
        val employee = employeeRepo.findById(employeeId, tenantId)
            ?: throw NoSuchElementException("Employee not found: $employeeId")

        val calculator = calculatorRegistry.forCountry(employee.country)
        return calculator.calculate(employee.baseSalary, PayrollContext(period = period))
    }

    override suspend fun getRoleData(employeeId: UUID, tenantId: UUID): Map<String, Any> {
        val employee = employeeRepo.findById(employeeId, tenantId)
            ?: throw NoSuchElementException("Employee not found: $employeeId")
        val breakdown = calculatePayrollBreakdown(employeeId, tenantId, "current")

        return mapOf(
            "employee" to "${employee.firstName} ${employee.lastName}",
            "country" to employee.country,
            "salary" to employee.baseSalary,
            "net" to breakdown.netPay,
            "deductions" to breakdown.employeeDeductions
        )
    }
}