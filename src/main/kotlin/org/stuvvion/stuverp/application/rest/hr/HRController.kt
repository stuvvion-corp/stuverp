package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.port.input.hr.ManagePayrollUseCase
import org.stuvvion.stuverp.core.saas.currentTenantId
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import java.util.*

@RestController
@RequestMapping("/api/v1/hr")
class HRController(
    private val payrollUseCase: ManagePayrollUseCase,
    private val access: HrAccessService,
) {
    // Expediente: EmployeeFileController. Asistencia: AttendanceController. Aquí queda el cálculo de nómina heredado.

    @PostMapping("/payroll/calculate")
    suspend fun calculate(@RequestBody req: Map<String, String>): ResponseEntity<Any> {
        access.require(HrPermission.COMPENSATION_READ)
        val empId = UUID.fromString(req["employeeId"] ?: throw IllegalArgumentException("Missing employeeId"))
        val period = req["period"] ?: throw IllegalArgumentException("Missing period")
        return ResponseEntity.ok(payrollUseCase.calculateNetPay(empId, currentTenantId(), period))
    }

    @GetMapping("/payroll/{employeeId}/breakdown")
    suspend fun getPayrollBreakdown(
        @PathVariable employeeId: UUID,
        @RequestParam period: String
    ): ResponseEntity<org.stuvvion.stuverp.core.model.hr.PayrollBreakdown> =
        access.require(HrPermission.COMPENSATION_READ).let { ResponseEntity.ok(payrollUseCase.calculatePayrollBreakdown(employeeId, currentTenantId(), period)) }
}
