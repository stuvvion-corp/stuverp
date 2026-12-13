package org.stuvvion.stuverp.core.model.hr.performance

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class Relation { SELF, MANAGER, PEER, SUBORDINATE }

/** Modelo de evaluación: define qué relaciones evalúan. */
enum class ReviewModel(val relations: Set<Relation>) {
    OBJECTIVES(setOf(Relation.MANAGER)),
    REVIEW_180(setOf(Relation.SELF, Relation.MANAGER)),
    REVIEW_360(setOf(Relation.SELF, Relation.MANAGER, Relation.PEER, Relation.SUBORDINATE)),
}

enum class CycleStatus { DRAFT, OPEN, CLOSED }

/**
 * Ciclo de evaluación. Toda la fórmula es configuración del ciclo (sin cifras en código): peso de metas vs competencias,
 * peso de cada relación evaluadora, tamaño mínimo de grupo para mostrar resultados anónimos y umbrales de la matriz de talento.
 */
data class ReviewCycle(
    val id: UUID,
    val tenantId: UUID,
    val name: String,
    val model: ReviewModel,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    /** % del resultado que aporta el cumplimiento de metas (0–100); el resto lo aportan las competencias. */
    val goalWeightPct: Int,
    /** % de cada relación sobre las competencias (suma 100 sobre las relaciones del modelo). */
    val relationWeights: Map<Relation, Int>,
    val minGroupSize: Int,
    /** Matriz de talento: desempeño BAJO si < lowBelow; ALTO si ≥ highFrom (0–100). */
    val lowBelow: Int,
    val highFrom: Int,
    val competencies: List<String>,
    val status: CycleStatus,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "name" to name, "model" to model.name, "period" to "$periodStart/$periodEnd", "goalWeightPct" to goalWeightPct,
        "relationWeights" to relationWeights.mapKeys { it.key.name }, "competencies" to competencies.size, "status" to status.name, "version" to version,
    )
}

data class Kpi(
    val id: UUID,
    val tenantId: UUID,
    val positionId: UUID,
    val code: String,
    val name: String,
    val unit: String,
    val defaultTarget: BigDecimal?,
    val active: Boolean,
    val createdAt: Instant,
)

enum class GoalScope { EMPLOYEE, ORG_UNIT }

enum class GoalStatus { ACTIVE, ACHIEVED, MISSED, CANCELLED }

data class Goal(
    val id: UUID,
    val tenantId: UUID,
    val cycleId: UUID,
    val scope: GoalScope,
    val employeeId: UUID?,
    val orgUnitId: UUID?,
    /** Meta departamental a la que esta meta individual contribuye. */
    val alignedToGoalId: UUID?,
    val kpiId: UUID?,
    val title: String,
    val description: String?,
    val unit: String,
    val target: BigDecimal,
    val progress: BigDecimal,
    /** Peso % dentro del ciclo del colaborador (las metas individuales activas suman ≤ 100). */
    val weight: Int,
    val status: GoalStatus,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    /** Cumplimiento 0..1 (tope 100 %: superar la meta no compensa otras). */
    fun attainment(): BigDecimal =
        if (target.signum() <= 0) BigDecimal.ZERO else progress.divide(target, 6, RoundingMode.HALF_UP).min(BigDecimal.ONE).max(BigDecimal.ZERO)

    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "title" to title, "scope" to scope.name, "employeeId" to employeeId?.toString(), "orgUnitId" to orgUnitId?.toString(),
        "target" to target.toPlainString(), "progress" to progress.toPlainString(), "weight" to weight, "status" to status.name, "version" to version,
    )
}

enum class ReviewStatus { OPEN, CALIBRATED, ACKNOWLEDGED }

/** Evaluación de un colaborador en un ciclo: el resultado calculado es una sugerencia; la nota final la fija una persona. */
data class PerformanceReview(
    val id: UUID,
    val tenantId: UUID,
    val cycleId: UUID,
    val employeeId: UUID,
    val status: ReviewStatus,
    val suggestedScore: BigDecimal?,
    val finalScore: BigDecimal?,
    /** Potencial 1 (bajo) a 3 (alto), juicio del evaluador. */
    val potential: Int?,
    val calibrationNote: String?,
    val calibratedBy: UUID?,
    val calibratedAt: Instant?,
    val employeeComment: String?,
    val acknowledgedAt: Instant?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "employeeId" to employeeId.toString(), "status" to status.name, "suggestedScore" to suggestedScore?.toPlainString(),
        "finalScore" to finalScore?.toPlainString(), "potential" to potential, "version" to version,
    )
}

enum class ResponseStatus { PENDING, SUBMITTED }

data class ReviewResponse(
    val id: UUID,
    val tenantId: UUID,
    val reviewId: UUID,
    val reviewerId: UUID,
    val relation: Relation,
    val status: ResponseStatus,
    /** Competencia → calificación 1..5. */
    val ratings: Map<String, Int>,
    val comments: String?,
    val submittedAt: Instant?,
)

enum class PlanStatus { ACTIVE, COMPLETED, CANCELLED }

data class ImprovementPlan(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val reviewId: UUID?,
    val reason: String,
    val startDate: LocalDate,
    val dueDate: LocalDate,
    val status: PlanStatus,
    val outcome: String?,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class ImprovementAction(
    val id: UUID,
    val tenantId: UUID,
    val planId: UUID,
    val description: String,
    val dueDate: LocalDate,
    val doneAt: Instant?,
    val doneNote: String?,
)

data class PerformanceResult(
    /** 0–100 o null si no hay metas. */
    val goalAttainment: BigDecimal?,
    /** 0–100 o null si no hay respuestas. */
    val competencyScore: BigDecimal?,
    /** Promedio 1–5 por relación con respuestas enviadas, y cuántas hubo. */
    val byRelation: Map<Relation, RelationScore>,
    val suggested: BigDecimal?,
    /** true si falta metas o competencias y el sugerido usa solo una parte. */
    val partial: Boolean,
)

data class RelationScore(val average: BigDecimal, val responses: Int)

/** Cálculo determinista y reproducible del resultado sugerido. */
object PerformanceCalculator {
    fun compute(cycle: ReviewCycle, goals: List<Goal>, responses: List<ReviewResponse>): PerformanceResult {
        val scored = goals.filter { it.status != GoalStatus.CANCELLED && it.weight > 0 }
        val goalPct = if (scored.isEmpty()) null else {
            val totalWeight = scored.sumOf { it.weight }
            scored.fold(BigDecimal.ZERO) { acc, g -> acc + g.attainment().multiply(BigDecimal(g.weight)) }
                .multiply(BigDecimal(100)).divide(BigDecimal(totalWeight), 2, RoundingMode.HALF_UP)
        }
        val groups = responses.filter { it.status == ResponseStatus.SUBMITTED && it.ratings.isNotEmpty() && it.relation in cycle.model.relations }
            .groupBy { it.relation }
            .mapValues { (_, list) ->
                val avg = list.map { r -> BigDecimal(r.ratings.values.sum()).divide(BigDecimal(r.ratings.size), 6, RoundingMode.HALF_UP) }
                    .reduce(BigDecimal::add).divide(BigDecimal(list.size), 2, RoundingMode.HALF_UP)
                RelationScore(avg, list.size)
            }
        val competency = if (groups.isEmpty()) null else {
            val weights = groups.keys.associateWith { cycle.relationWeights[it] ?: 0 }
            val total = weights.values.sum()
            val avg5 = if (total == 0) {
                groups.values.map { it.average }.reduce(BigDecimal::add).divide(BigDecimal(groups.size), 6, RoundingMode.HALF_UP)
            } else {
                groups.entries.fold(BigDecimal.ZERO) { acc, (rel, s) -> acc + s.average.multiply(BigDecimal(weights.getValue(rel))) }
                    .divide(BigDecimal(total), 6, RoundingMode.HALF_UP)
            }
            avg5.multiply(BigDecimal(100)).divide(BigDecimal(5), 2, RoundingMode.HALF_UP)
        }
        val suggested = when {
            goalPct != null && competency != null -> (goalPct.multiply(BigDecimal(cycle.goalWeightPct)) +
                competency.multiply(BigDecimal(100 - cycle.goalWeightPct))).divide(BigDecimal(100), 2, RoundingMode.HALF_UP)
            else -> goalPct ?: competency
        }
        return PerformanceResult(goalPct, competency, groups, suggested, partial = suggested != null && (goalPct == null || competency == null))
    }
}
