package org.stuvvion.stuverp.core.model.hr.development

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Competencia que exige un cargo, con el nivel mínimo (1–5). `critical` marca las imprescindibles para la sucesión. */
data class PositionRequirement(val competency: String, val requiredLevel: Int, val critical: Boolean)

enum class TrainingModality { IN_PERSON, VIRTUAL, BLENDED }

/** Curso del catálogo. `competencies` = competencia → nivel que el curso permite acreditar al aprobarlo. */
data class TrainingCourse(
    val id: UUID,
    val tenantId: UUID,
    val code: String,
    val name: String,
    val description: String?,
    val provider: String?,
    val modality: TrainingModality,
    val hours: BigDecimal,
    val competencies: Map<String, Int>,
    /** Si se define, aprobar el curso registra una certificación en el expediente con este emisor. */
    val certificationIssuer: String?,
    val certificationValidityMonths: Int?,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "code" to code, "name" to name, "modality" to modality.name, "hours" to hours.toPlainString(), "competencies" to competencies,
        "certificationIssuer" to certificationIssuer, "certificationValidityMonths" to certificationValidityMonths, "active" to active, "version" to version,
    )
}

enum class SessionStatus { PLANNED, COMPLETED, CANCELLED }

/** Convocatoria de un curso: cupo, fechas y criterios de aprobación (configuración, no código). */
data class TrainingSession(
    val id: UUID,
    val tenantId: UUID,
    val courseId: UUID,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val capacity: Int,
    val location: String?,
    val instructor: String?,
    val costPerParticipant: BigDecimal?,
    /** Asistencia mínima (%) para aprobar. */
    val minAttendancePct: Int,
    /** Nota mínima (0–100) para aprobar; null = solo asistencia. */
    val passingScore: BigDecimal?,
    val status: SessionStatus,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "courseId" to courseId.toString(), "period" to "$startDate/$endDate", "capacity" to capacity, "minAttendancePct" to minAttendancePct,
        "passingScore" to passingScore?.toPlainString(), "status" to status.name, "version" to version,
    )
}

enum class EnrollmentStatus { REQUESTED, ENROLLED, REJECTED, WITHDRAWN, PASSED, FAILED;
    val occupiesSeat get() = this == ENROLLED || this == PASSED || this == FAILED
    val open get() = this == REQUESTED || this == ENROLLED
}

data class TrainingEnrollment(
    val id: UUID,
    val tenantId: UUID,
    val sessionId: UUID,
    val employeeId: UUID,
    val status: EnrollmentStatus,
    val reason: String?,
    val requestedBy: UUID,
    val decidedBy: UUID?,
    val decisionComment: String?,
    val attendancePct: Int?,
    val score: BigDecimal?,
    val certificationId: UUID?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "sessionId" to sessionId.toString(), "employeeId" to employeeId.toString(), "status" to status.name, "attendancePct" to attendancePct,
        "score" to score?.toPlainString(), "version" to version,
    )
}

/** Paso de un plan de carrera: cargo y permanencia mínima (meses) en el paso anterior antes de optar a él. */
data class CareerStep(val positionId: UUID, val minMonthsInPrevious: Int)

data class CareerPath(
    val id: UUID,
    val tenantId: UUID,
    val name: String,
    val description: String?,
    val steps: List<CareerStep>,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf("name" to name, "steps" to steps.map { "${it.positionId}:${it.minMonthsInPrevious}" }, "active" to active, "version" to version)
}

enum class CareerPlanStatus { ACTIVE, ACHIEVED, CANCELLED }

/** Plan de carrera individual: cargo objetivo dentro de una ruta, mentor y fecha objetivo. Lo decide una persona. */
data class CareerPlan(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val pathId: UUID,
    val targetPositionId: UUID,
    val mentorId: UUID?,
    val targetDate: LocalDate,
    val notes: String?,
    val status: CareerPlanStatus,
    val outcome: String?,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "employeeId" to employeeId.toString(), "pathId" to pathId.toString(), "targetPositionId" to targetPositionId.toString(),
        "mentorId" to mentorId?.toString(), "targetDate" to targetDate.toString(), "status" to status.name, "version" to version,
    )
}

enum class Level3 { LOW, MEDIUM, HIGH }

enum class SuccessionStatus { ACTIVE, CLOSED }

/** Plan de sucesión de un cargo crítico. Información confidencial (`SUCCESSION_MANAGE`). */
data class SuccessionPlan(
    val id: UUID,
    val tenantId: UUID,
    val positionId: UUID,
    val criticality: Level3,
    val vacancyRisk: Level3,
    val notes: String?,
    val status: SuccessionStatus,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "positionId" to positionId.toString(), "criticality" to criticality.name, "vacancyRisk" to vacancyRisk.name, "status" to status.name, "version" to version,
    )
}

/** Disponibilidad del sucesor: juicio humano documentado, no un cálculo. */
enum class Readiness { READY_NOW, READY_1_2_YEARS, READY_3_PLUS_YEARS }

data class SuccessionCandidate(
    val id: UUID,
    val tenantId: UUID,
    val planId: UUID,
    val employeeId: UUID,
    val readiness: Readiness,
    val justification: String,
    val nominatedBy: UUID,
    val active: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class CompetencyGap(
    val competency: String,
    val requiredLevel: Int,
    /** Último nivel valorado; null si nunca se valoró. */
    val currentLevel: Int?,
    val gap: Int,
    val critical: Boolean,
)

data class GapAnalysis(
    val gaps: List<CompetencyGap>,
    /** % de requisitos cumplidos (0–100); 100 si el cargo no define requisitos. */
    val coveragePct: BigDecimal,
    val criticalGaps: Int,
)

/** Brechas deterministas: requisito del cargo vs último nivel valorado de cada competencia (nombre sin distinguir mayúsculas). */
object GapCalculator {
    fun compute(requirements: List<PositionRequirement>, latestLevels: Map<String, Int>): GapAnalysis {
        val byKey = latestLevels.mapKeys { it.key.trim().lowercase() }
        val gaps = requirements.map { r ->
            val cur = byKey[r.competency.trim().lowercase()]
            CompetencyGap(r.competency, r.requiredLevel, cur, (r.requiredLevel - (cur ?: 0)).coerceAtLeast(0), r.critical)
        }
        val coverage = if (gaps.isEmpty()) BigDecimal("100.00")
        else BigDecimal(gaps.count { it.gap == 0 } * 100).divide(BigDecimal(gaps.size), 2, RoundingMode.HALF_UP)
        return GapAnalysis(gaps, coverage, gaps.count { it.critical && it.gap > 0 })
    }
}
