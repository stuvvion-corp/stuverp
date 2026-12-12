package org.stuvvion.stuverp.core.model.hr.offboarding

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Tipo de salida y sus reglas de liquidación (datos del tenant, con referencia legal).
 * - Bonificación por años ([severanceRatePerYear]): tasa × última remuneración × años de servicio (fracción proporcional).
 * - Indemnización: si años ≤ [indemnityYearsThreshold] ⇒ [indemnityMinMonths]; si no ⇒ min(años × [indemnityMonthsPerYear], [indemnityMaxMonths])
 *   meses de la última remuneración. [roundUpPartialYears]: la fracción de año cuenta como año completo.
 */
data class SeparationType(
    val id: UUID,
    val tenantId: UUID,
    val code: String,
    val name: String,
    /** El colaborador puede iniciarla desde autoservicio (p. ej. renuncia). */
    val selfService: Boolean,
    val paysUnusedVacation: Boolean,
    val severanceRatePerYear: BigDecimal?,
    val indemnityEnabled: Boolean,
    val indemnityYearsThreshold: Int?,
    val indemnityMinMonths: BigDecimal?,
    val indemnityMonthsPerYear: BigDecimal?,
    val indemnityMaxMonths: BigDecimal?,
    val roundUpPartialYears: Boolean,
    val legalReference: String?,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun rules(): Map<String, Any?> = mapOf(
        "code" to code, "paysUnusedVacation" to paysUnusedVacation, "severanceRatePerYear" to severanceRatePerYear?.stripTrailingZeros()?.toPlainString(),
        "indemnityEnabled" to indemnityEnabled, "indemnityYearsThreshold" to indemnityYearsThreshold,
        "indemnityMinMonths" to indemnityMinMonths?.stripTrailingZeros()?.toPlainString(), "indemnityMonthsPerYear" to indemnityMonthsPerYear?.stripTrailingZeros()?.toPlainString(),
        "indemnityMaxMonths" to indemnityMaxMonths?.stripTrailingZeros()?.toPlainString(), "roundUpPartialYears" to roundUpPartialYears, "legalReference" to legalReference,
    )

    fun auditSnapshot(): Map<String, Any?> = rules() + mapOf("name" to name, "selfService" to selfService, "active" to active, "version" to version)
}

enum class SeparationStatus { REQUESTED, APPROVED, REJECTED, CANCELLED, CLOSED }

data class Separation(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val typeId: UUID,
    val status: SeparationStatus,
    val noticeDate: LocalDate,
    val lastWorkingDay: LocalDate,
    val reason: String?,
    val requestedBy: UUID,
    val decidedBy: UUID?,
    val decidedAt: Instant?,
    val decisionComment: String?,
    val closedBy: UUID?,
    val closedAt: Instant?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "separationId" to id.toString(), "typeId" to typeId.toString(), "status" to status.name, "noticeDate" to noticeDate.toString(),
        "lastWorkingDay" to lastWorkingDay.toString(), "decisionComment" to decisionComment, "version" to version,
    )
}

enum class TaskKind { ASSET_RETURN, ACCESS_REVOCATION, EXIT_INTERVIEW, DOCUMENT_SIGNATURE, OTHER }

data class SeparationTask(
    val id: UUID,
    val tenantId: UUID,
    val separationId: UUID,
    val kind: TaskKind,
    val description: String,
    val done: Boolean,
    val notes: String?,
    val doneBy: UUID?,
    val doneAt: Instant?,
    val version: Long,
    val createdAt: Instant,
)

enum class AdjustmentKind { EARNING, DEDUCTION }

data class SeparationAdjustment(
    val id: UUID,
    val tenantId: UUID,
    val separationId: UUID,
    val kind: AdjustmentKind,
    val amount: BigDecimal,
    val description: String,
    val createdBy: UUID,
    val createdAt: Instant,
)

enum class SettlementStatus { CALCULATED, APPROVED }

data class SettlementEntry(val code: String, val kind: AdjustmentKind, val amount: BigDecimal, val basis: String? = null)

data class Settlement(
    val id: UUID,
    val tenantId: UUID,
    val separationId: UUID,
    val status: SettlementStatus,
    val totalEarnings: BigDecimal,
    val totalDeductions: BigDecimal,
    val net: BigDecimal,
    val entries: List<SettlementEntry>,
    /** Datos de entrada (parámetros, reglas del tipo, saldos) para reproducir el cálculo. */
    val inputs: Map<String, String?>,
    val calculatedBy: UUID,
    val calculatedAt: Instant,
    val approvedBy: UUID?,
    val approvedAt: Instant?,
    val version: Long,
)

data class TurnoverMonth(val month: String, val headcountStart: Int, val headcountEnd: Int, val separations: Int,
                         val byType: Map<String, Int>, val rate: BigDecimal)
