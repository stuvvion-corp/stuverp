package org.stuvvion.stuverp.core.model.hr.leave

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

enum class LeaveUnit { DAYS, HOURS }

/** CALENDAR: todos los días del rango. WORKING: solo días laborables según la jornada del colaborador, sin feriados. */
enum class CountMode { CALENDAR, WORKING }

data class LeaveType(
    val id: UUID,
    val tenantId: UUID,
    val code: String,
    val name: String,
    val unit: LeaveUnit,
    val countMode: CountMode,
    val paid: Boolean,
    /** Se descuenta del saldo de vacaciones. */
    val deductsVacation: Boolean,
    /** Exige un documento de respaldo del expediente (p. ej. certificado médico). */
    val requiresDocument: Boolean,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "code" to code, "name" to name, "unit" to unit.name, "countMode" to countMode.name, "paid" to paid,
        "deductsVacation" to deductsVacation, "requiresDocument" to requiresDocument, "active" to active, "version" to version,
    )
}

/**
 * Parámetros de acumulación de vacaciones vigentes desde [effectiveFrom]. Por año de servicio cumplido n:
 * `baseDays + min(max(0, n − extraAfterYears) × extraDaysPerYear, maxExtraDays)`.
 */
data class VacationPolicy(
    val id: UUID,
    val tenantId: UUID,
    val effectiveFrom: LocalDate,
    val baseDays: Int,
    val extraAfterYears: Int,
    val extraDaysPerYear: Int,
    val maxExtraDays: Int,
    val legalReference: String?,
    val createdBy: UUID,
    val createdAt: Instant,
) {
    fun daysForServiceYear(n: Int): Int = baseDays + minOf(maxOf(0, n - extraAfterYears) * extraDaysPerYear, maxExtraDays)
}

data class LeaveAdjustment(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val days: BigDecimal,
    val reason: String,
    val createdBy: UUID,
    val createdAt: Instant,
)

enum class LeaveStatus { PENDING, APPROVED, REJECTED, CANCELLED }

data class LeaveRequest(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val leaveTypeId: UUID,
    val startDate: LocalDate,
    val endDate: LocalDate,
    /** Solo en permisos por horas (mismo día). */
    val startTime: LocalTime?,
    val endTime: LocalTime?,
    val quantity: BigDecimal,
    val unit: LeaveUnit,
    /** Copiado del tipo al solicitar: un cambio posterior del tipo no altera saldos ya comprometidos. */
    val deductsVacation: Boolean,
    val status: LeaveStatus,
    val reason: String?,
    val documentId: UUID?,
    val requestedBy: UUID,
    val decidedBy: UUID?,
    val decidedAt: Instant?,
    val decisionComment: String?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "leaveTypeId" to leaveTypeId.toString(), "startDate" to startDate.toString(), "endDate" to endDate.toString(),
        "startTime" to startTime?.toString(), "endTime" to endTime?.toString(), "quantity" to quantity.toPlainString(), "unit" to unit.name,
        "status" to status.name, "documentId" to documentId?.toString(), "decisionComment" to decisionComment, "version" to version,
    )
}

/** Saldo de vacaciones en días. available = earned + adjustments − taken − pending. */
data class VacationBalance(
    val employeeId: UUID,
    val asOf: LocalDate,
    val completedServiceYears: Int,
    val earned: BigDecimal,
    val adjustments: BigDecimal,
    val taken: BigDecimal,
    val pending: BigDecimal,
    val available: BigDecimal,
    val nextAccrualOn: LocalDate,
    val nextAccrualDays: Int?,
)

/** Ausencia aprobada para el cálculo de asistencia. Horas: [startTime]/[endTime] sobre [date]. */
data class ApprovedAbsence(val date: LocalDate, val label: String, val startTime: LocalTime?, val endTime: LocalTime?)
