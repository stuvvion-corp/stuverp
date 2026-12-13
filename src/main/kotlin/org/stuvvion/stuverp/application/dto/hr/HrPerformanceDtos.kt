package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.performance.*
import org.stuvvion.stuverp.core.service.hr.performance.*
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class CycleRequest(
    val name: String,
    val model: ReviewModel,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val goalWeightPct: Int,
    val relationWeights: Map<Relation, Int>,
    val minGroupSize: Int,
    val lowBelow: Int,
    val highFrom: Int,
    val competencies: List<String>,
    val version: Long? = null,
) {
    fun toCommand() = CycleCommand(name, model, periodStart, periodEnd, goalWeightPct, relationWeights, minGroupSize, lowBelow, highFrom, competencies)
}

data class KpiRequest(val positionId: UUID, val code: String, val name: String, val unit: String, val defaultTarget: BigDecimal? = null) {
    fun toCommand() = KpiCommand(positionId, code, name, unit, defaultTarget)
}

data class ActiveRequest(val active: Boolean)

data class GoalRequest(
    val cycleId: UUID,
    val employeeId: UUID? = null,
    val orgUnitId: UUID? = null,
    val alignedToGoalId: UUID? = null,
    val kpiId: UUID? = null,
    val title: String,
    val description: String? = null,
    val unit: String = "",
    val target: BigDecimal,
    val weight: Int = 0,
) {
    fun toCommand() = GoalCommand(cycleId, employeeId, orgUnitId, alignedToGoalId, kpiId, title, description, unit, target, weight)
}

data class GoalProgressRequest(val version: Long, val progress: BigDecimal, val status: GoalStatus = GoalStatus.ACTIVE)
data class StartReviewsRequest(val reviews: List<ReviewSetup>)
data class SubmitRequest(val ratings: Map<String, Int>, val comments: String? = null)
data class CalibrationRequest(val version: Long, val finalScore: BigDecimal, val potential: Int? = null, val note: String? = null) {
    fun toCommand() = CalibrationCommand(finalScore, potential, note)
}
data class AcknowledgeRequest(val version: Long, val comment: String? = null)
data class PlanRequest(val employeeId: UUID, val reviewId: UUID? = null, val reason: String, val startDate: LocalDate, val dueDate: LocalDate, val actions: List<ActionCommand>) {
    fun toCommand() = PlanCommand(employeeId, reviewId, reason, startDate, dueDate, actions)
}
data class ActionDoneRequest(val note: String? = null)
data class PlanCloseRequest(val version: Long, val status: PlanStatus, val outcome: String)
