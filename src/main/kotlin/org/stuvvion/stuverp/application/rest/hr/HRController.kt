package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.hr.EmployeeCreateRequest
import org.stuvvion.stuverp.application.dto.request.hr.AttendancePunchRequest
import org.stuvvion.stuverp.core.model.hr.Employee
import org.stuvvion.stuverp.core.port.input.hr.ManageEmployeeUseCase
import org.stuvvion.stuverp.core.port.input.hr.ManageAttendanceUseCase
import org.stuvvion.stuverp.core.port.input.hr.ManagePayrollUseCase
import org.stuvvion.stuverp.core.saas.currentTenantId
import jakarta.validation.Valid
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import java.time.ZoneOffset
import java.util.*

@RestController
@RequestMapping("/api/v1/hr")
class HRController(
    private val employeeUseCase: ManageEmployeeUseCase,
    private val attendanceUseCase: ManageAttendanceUseCase,
    private val payrollUseCase: ManagePayrollUseCase,
    private val access: HrAccessService,
) {
    // El modelo Employee actual expone el salario sin enmascarar: se exige además el permiso de remuneración (fail-closed)
    // hasta que el expediente (incremento 2) separe los campos sensibles.

    @PostMapping("/employees")
    suspend fun createEmployee(
        @Valid @RequestBody request: EmployeeCreateRequest
    ): ResponseEntity<Employee> {
        access.require(HrPermission.EMPLOYEE_WRITE); access.require(HrPermission.COMPENSATION_WRITE)
        val employee = Employee(
            tenantId = currentTenantId(),
            firstName = request.firstName,
            lastName = request.lastName,
            rucOrCedula = request.taxId,
            email = request.email ?: "",
            baseSalary = request.baseSalary,
            hireDate = request.hiredAt.atStartOfDay().toInstant(ZoneOffset.UTC)
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(employeeUseCase.createEmployee(employee))
    }

    @GetMapping("/employees/{id}")
    suspend fun getEmployee(@PathVariable id: UUID): ResponseEntity<Employee> {
        access.require(HrPermission.EMPLOYEE_READ); access.require(HrPermission.COMPENSATION_READ)
        val employee = employeeUseCase.getEmployee(id, currentTenantId())
            ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok(employee)
    }

    @GetMapping("/employees")
    suspend fun listEmployees(): ResponseEntity<List<Employee>> {
        access.require(HrPermission.EMPLOYEE_READ); access.require(HrPermission.COMPENSATION_READ)
        return ResponseEntity.ok(employeeUseCase.listEmployees(currentTenantId()))
    }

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

    @PostMapping("/attendance/punch-in")
    suspend fun punchIn(@Valid @RequestBody req: AttendancePunchRequest): ResponseEntity<UUID> {
        access.require(HrPermission.EMPLOYEE_WRITE)
        val recordId = attendanceUseCase.punchIn(req.employeeId, req.lat, req.lon, "127.0.0.1")
        return ResponseEntity.ok(recordId)
    }

    @PostMapping("/attendance/punch-out/{id}")
    suspend fun punchOut(@PathVariable id: UUID): ResponseEntity<Boolean> {
        access.require(HrPermission.EMPLOYEE_WRITE)
        return ResponseEntity.ok(attendanceUseCase.punchOut(id))
    }
}