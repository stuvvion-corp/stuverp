package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.employee.IdType
import org.stuvvion.stuverp.core.model.hr.recruitment.*
import org.stuvvion.stuverp.core.service.hr.recruitment.*
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class RequisitionRequest(
    val positionId: UUID,
    val openings: Int,
    val justification: String,
    val contractType: String,
    val salaryMin: BigDecimal,
    val salaryMax: BigDecimal,
    val competencies: List<RequiredCompetency> = emptyList(),
    val version: Long? = null,
) {
    fun toCommand() = RequisitionCommand(positionId, openings, justification, contractType, salaryMin, salaryMax, competencies)
}

data class ApprovalRequest(val version: Long, val step: ApprovalStep, val comment: String? = null)

data class VacancyRequest(
    val title: String,
    val description: String? = null,
    val requirements: String? = null,
    val openings: Int = 1,
    val closesOn: LocalDate? = null,
    val published: Boolean = false,
    val status: VacancyStatus = VacancyStatus.OPEN,
    val version: Long? = null,
) {
    fun toCommand() = VacancyCommand(title, description, requirements, openings, closesOn, published)
}

data class StageRequest(val code: String? = null, val name: String, val position: Int, val active: Boolean = true)

data class CandidateRequest(
    val firstName: String,
    val lastName: String,
    val idType: IdType? = null,
    val idNumber: String? = null,
    val email: String? = null,
    val phone: String? = null,
    val source: String,
    val summary: String? = null,
    val competencies: List<CandidateCompetency> = emptyList(),
) {
    fun toCommand() = CandidateCommand(firstName, lastName, idType, idNumber, email, phone, source, summary, competencies)
}

data class ConsentRequest(val accepted: Boolean, val version: String, val retentionDays: Int) {
    fun toCommand() = ConsentCommand(accepted, version, retentionDays)
}

data class RegisterCandidateRequest(val candidate: CandidateRequest, val consent: ConsentRequest)
data class UpdateCandidateRequest(val version: Long, val candidate: CandidateRequest)
data class ReasonRequest(val reason: String)
data class ApplyRequest(val candidateId: UUID, val source: String? = null)
data class ImportRequest(val rows: List<RegisterCandidateRequest>)
data class MoveStageRequest(val version: Long, val stageId: UUID, val comment: String? = null)
data class CloseApplicationRequest(val version: Long, val reason: String)

data class EvaluationRequest(
    val kind: EvaluationKind,
    val score: BigDecimal? = null,
    val criteria: Map<String, Int> = emptyMap(),
    val comments: String? = null,
    val justification: String? = null,
) {
    fun toCommand() = EvaluationCommand(kind, score, criteria, comments, justification)
}

data class OfferRequest(val salary: BigDecimal, val startDate: LocalDate, val managerId: UUID? = null, val conditions: String? = null) {
    fun toCommand() = OfferCommand(salary, startDate, managerId, conditions)
}

data class OfferDecisionRequest(val version: Long, val approve: Boolean, val comment: String? = null)
data class OfferResponseRequest(val version: Long, val accepted: Boolean, val comment: String? = null)
