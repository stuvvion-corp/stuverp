package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.development.*
import org.stuvvion.stuverp.core.service.hr.development.*
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class RequirementsRequest(val requirements: List<PositionRequirement>)

data class CourseRequest(
    val code: String,
    val name: String,
    val description: String? = null,
    val provider: String? = null,
    val modality: TrainingModality,
    val hours: BigDecimal,
    val competencies: Map<String, Int> = emptyMap(),
    val certificationIssuer: String? = null,
    val certificationValidityMonths: Int? = null,
    val active: Boolean = true,
    val version: Long? = null,
) {
    fun toCommand() = CourseCommand(code, name, description, provider, modality, hours, competencies, certificationIssuer, certificationValidityMonths)
}

data class SessionRequest(
    val courseId: UUID,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val capacity: Int,
    val location: String? = null,
    val instructor: String? = null,
    val costPerParticipant: BigDecimal? = null,
    val minAttendancePct: Int,
    val passingScore: BigDecimal? = null,
) {
    fun toCommand() = SessionCommand(courseId, startDate, endDate, capacity, location, instructor, costPerParticipant, minAttendancePct, passingScore)
}

data class ReasonVersionRequest(val version: Long, val reason: String)
data class EnrollRequest(val employeeId: UUID? = null, val reason: String? = null)
data class EnrollmentDecisionRequest(val version: Long, val approve: Boolean, val comment: String? = null)
data class WithdrawRequest(val version: Long, val reason: String? = null)
data class TrainingResultRequest(val version: Long, val attendancePct: Int, val score: BigDecimal? = null)

data class CareerPathRequest(val name: String, val description: String? = null, val steps: List<CareerStep>, val active: Boolean = true, val version: Long? = null) {
    fun toCommand() = CareerPathCommand(name, description, steps)
}

data class CareerPlanRequest(val employeeId: UUID, val pathId: UUID, val targetPositionId: UUID, val mentorId: UUID? = null, val targetDate: LocalDate, val notes: String? = null) {
    fun toCommand() = CareerPlanCommand(employeeId, pathId, targetPositionId, mentorId, targetDate, notes)
}

data class CareerPlanCloseRequest(val version: Long, val status: CareerPlanStatus, val outcome: String)

data class SuccessionRequest(val positionId: UUID, val criticality: Level3, val vacancyRisk: Level3, val notes: String? = null) {
    fun toCommand() = SuccessionPlanCommand(positionId, criticality, vacancyRisk, notes)
}

data class SuccessionUpdateRequest(val version: Long, val criticality: Level3, val vacancyRisk: Level3, val notes: String? = null, val status: SuccessionStatus = SuccessionStatus.ACTIVE)
data class NominationRequest(val employeeId: UUID, val readiness: Readiness, val justification: String)
data class RemovalRequest(val reason: String)
