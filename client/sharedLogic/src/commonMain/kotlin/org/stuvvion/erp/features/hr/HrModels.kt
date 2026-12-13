package org.stuvvion.erp.features.hr

import kotlinx.serialization.Serializable

/*
 * Contratos de /api/v1/hr del backend stuverp (application/rest/hr + core/model/hr).
 * Fechas ISO-8601 como String; montos como String para no perder precisión (BigDecimal en el backend).
 * Enums como String: valores desconocidos no rompen el cliente.
 */

@Serializable
data class HrAccess(
    val userId: String,
    val tenantId: String,
    val owner: Boolean = false,
    val roles: List<String> = emptyList(),
    val permissions: List<String> = emptyList(),
) {
    fun can(permission: String): Boolean = owner || permission in permissions
}

object HrPermission {
    const val ORG_READ = "ORG_READ"; const val ORG_WRITE = "ORG_WRITE"
    const val EMPLOYEE_READ = "EMPLOYEE_READ"; const val EMPLOYEE_WRITE = "EMPLOYEE_WRITE"
    const val COMPENSATION_READ = "COMPENSATION_READ"
    const val ATTENDANCE_READ = "ATTENDANCE_READ"
    const val LEAVE_READ = "LEAVE_READ"; const val LEAVE_APPROVE = "LEAVE_APPROVE"
    const val PAYROLL_READ = "PAYROLL_READ"; const val PAYROLL_WRITE = "PAYROLL_WRITE"; const val PAYROLL_APPROVE = "PAYROLL_APPROVE"
}

@Serializable
data class Employee(
    val id: String,
    val idType: String,
    val idNumber: String,
    val firstName: String,
    val lastName: String,
    val email: String? = null,
    val personalEmail: String? = null,
    val phone: String? = null,
    val address: String? = null,
    val birthDate: String? = null,
    val nationality: String? = null,
    val hireDate: String,
    val status: String,
    val positionId: String? = null,
    val orgUnitId: String? = null,
    val managerId: String? = null,
    /** null cuando el usuario no tiene COMPENSATION_READ. */
    val baseSalary: String? = null,
    val version: Long,
) {
    val fullName: String get() = "$firstName $lastName"
}

@Serializable
data class EmployeeFilter(
    val status: String? = null,
    val orgUnitId: String? = null,
    val positionId: String? = null,
    val search: String? = null,
    val limit: Int = 50,
    val offset: Int = 0,
)

@Serializable
data class PersonalData(
    val idType: String,
    val idNumber: String,
    val firstName: String,
    val lastName: String,
    val email: String? = null,
    val personalEmail: String? = null,
    val phone: String? = null,
    val address: String? = null,
    val birthDate: String? = null,
    val nationality: String? = null,
    val version: Long? = null,
)

@Serializable
data class HireRequest(
    val personal: PersonalData,
    val hireDate: String,
    val positionId: String,
    val managerId: String? = null,
    val baseSalary: String,
    val notes: String? = null,
)

@Serializable data class StatusRequest(val version: Long, val status: String)
@Serializable data class VersionRequest(val version: Long)

@Serializable
data class OrgUnit(
    val id: String,
    val parentId: String? = null,
    val type: String,
    val code: String,
    val name: String,
    val description: String? = null,
    val costCenterId: String? = null,
    val managerEmployeeId: String? = null,
    val active: Boolean = true,
    val version: Long,
)

@Serializable
data class OrgUnitRequest(
    val parentId: String? = null,
    val type: String,
    val code: String,
    val name: String,
    val description: String? = null,
    val costCenterId: String? = null,
    val managerEmployeeId: String? = null,
    val version: Long? = null,
)

@Serializable
data class CostCenter(val id: String, val code: String, val name: String, val description: String? = null, val active: Boolean = true, val version: Long)

@Serializable
data class CostCenterRequest(val code: String, val name: String, val description: String? = null, val version: Long? = null)

@Serializable
data class Position(
    val id: String,
    val orgUnitId: String,
    val code: String,
    val title: String,
    val description: String? = null,
    val reportsToPositionId: String? = null,
    val headcount: Int = 1,
    val salaryMin: String? = null,
    val salaryMax: String? = null,
    val active: Boolean = true,
    val version: Long,
)

@Serializable
data class PositionRequest(
    val orgUnitId: String,
    val code: String,
    val title: String,
    val description: String? = null,
    val reportsToPositionId: String? = null,
    val headcount: Int = 1,
    val salaryMin: String? = null,
    val salaryMax: String? = null,
    val version: Long? = null,
)

@Serializable
data class LeaveType(
    val id: String,
    val code: String,
    val name: String,
    /** DAYS | HOURS */
    val unit: String,
    val countMode: String,
    val paid: Boolean,
    val deductsVacation: Boolean,
    val requiresDocument: Boolean,
    val active: Boolean = true,
    val version: Long,
)

@Serializable
data class LeaveRequest(
    val id: String,
    val employeeId: String,
    val leaveTypeId: String,
    val startDate: String,
    val endDate: String,
    val startTime: String? = null,
    val endTime: String? = null,
    val quantity: String,
    val unit: String,
    val deductsVacation: Boolean = false,
    /** PENDING | APPROVED | REJECTED | CANCELLED */
    val status: String,
    val reason: String? = null,
    val decisionComment: String? = null,
    val version: Long,
    val createdAt: String? = null,
)

@Serializable
data class LeaveRequestBody(
    val leaveTypeId: String,
    val startDate: String,
    val endDate: String,
    val startTime: String? = null,
    val endTime: String? = null,
    val reason: String? = null,
    val documentId: String? = null,
)

@Serializable data class LeaveDecision(val version: Long, val comment: String? = null)

@Serializable
data class VacationBalance(
    val employeeId: String,
    val asOf: String,
    val completedServiceYears: Int,
    val earned: String,
    val adjustments: String,
    val taken: String,
    val pending: String,
    val available: String,
    val nextAccrualOn: String,
    val nextAccrualDays: Int? = null,
)

@Serializable
data class SelfPunchRequest(
    /** IN | OUT */
    val type: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
)

@Serializable
data class Punch(val id: String, val employeeId: String, val at: String, val type: String, val source: String, val voided: Boolean = false)

@Serializable
data class DailyAttendance(
    val date: String,
    /** PRESENT | LATE | ABSENT | INCOMPLETE | HOLIDAY | REST_DAY | NO_SCHEDULE | PENDING | ON_LEAVE */
    val status: String,
    val scheduledStart: String? = null,
    val scheduledEnd: String? = null,
    val scheduledMinutes: Long = 0,
    val holiday: String? = null,
    val leaves: List<String> = emptyList(),
    val firstIn: String? = null,
    val lastOut: String? = null,
    val workedMinutes: Long = 0,
    val lateMinutes: Long = 0,
    val earlyLeaveMinutes: Long = 0,
    val extraMinutes: Long = 0,
    val anomalies: List<String> = emptyList(),
)

@Serializable
data class PayrollRun(
    val id: String,
    /** Primer día del período (AAAA-MM-01). */
    val period: String,
    /** DRAFT | CALCULATED | APPROVED */
    val status: String,
    val employees: Int,
    val totalGross: String,
    val totalNet: String,
    val totalEmployer: String,
    val calculatedAt: String? = null,
    val approvedAt: String? = null,
    val version: Long,
)

@Serializable
data class PayrollEntry(val code: String, val kind: String, val amount: String, val quantity: String? = null)

@Serializable
data class PayrollLine(
    val id: String,
    val runId: String,
    val employeeId: String,
    val daysPaid: String,
    val gross: String,
    val deductions: String,
    val net: String,
    val employerCost: String,
    val entries: List<PayrollEntry> = emptyList(),
    val warnings: List<String> = emptyList(),
)

@Serializable
data class Payslip(val period: String, val runId: String, val line: PayrollLine)
