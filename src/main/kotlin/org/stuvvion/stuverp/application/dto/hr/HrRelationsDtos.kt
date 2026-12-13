package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.relations.*
import org.stuvvion.stuverp.core.service.hr.relations.*
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class PublicationRequest(
    val type: PublicationType,
    val code: String,
    val title: String,
    val body: String,
    val audienceKind: AudienceKind = AudienceKind.ALL,
    val audienceIds: List<UUID> = emptyList(),
    val requiresAck: Boolean = false,
    val effectiveDate: LocalDate,
    val version: Long? = null,
) {
    fun toCommand() = PublicationCommand(type, code, title, body, audienceKind, audienceIds, requiresAck, effectiveDate)
}

data class CommitteeRequest(val name: String, val purpose: String? = null, val members: List<CommitteeMember>, val active: Boolean = true, val version: Long? = null) {
    fun toCommand() = CommitteeCommand(name, purpose, members)
}

data class MinutesRequest(
    val committeeId: UUID? = null,
    val title: String,
    val meetingDate: LocalDate,
    val attendees: List<UUID>,
    val agenda: String,
    val discussion: String? = null,
    val agreements: List<Agreement> = emptyList(),
    val version: Long? = null,
) {
    fun toCommand() = MinutesCommand(committeeId, title, meetingDate, attendees, agenda, discussion, agreements)
}

data class RequestTypeRequest(val code: String, val name: String, val description: String? = null, val steps: List<ApproverKind>, val active: Boolean = true, val version: Long? = null) {
    fun toCommand() = RequestTypeCommand(code, name, description, steps)
}

data class InstitutionalRequestBody(val typeId: UUID, val subject: String, val detail: String)
data class DecisionRequest(val version: Long, val approve: Boolean, val comment: String? = null)

data class ReportRequest(val category: ReportCategory, val description: String, val anonymous: Boolean = true, val involvedEmployeeIds: List<UUID> = emptyList()) {
    fun toCommand() = ReportCommand(category, description, anonymous, involvedEmployeeIds)
}

data class TrackingRequest(val trackingCode: String, val accessKey: String, val text: String? = null)
data class InvestigatorsRequest(val version: Long, val userIds: List<UUID>)
data class CaseEntryRequest(val kind: EntryKind, val text: String)
data class CaseResolutionRequest(val version: Long, val status: CaseStatus, val resolution: String, val messageToReporter: String? = null)

data class DisciplinaryRequest(val employeeId: UUID, val facts: String, val severity: FaultSeverity, val regulationId: UUID? = null, val sourceCaseId: UUID? = null) {
    fun toCommand() = DisciplinaryCommand(employeeId, facts, severity, regulationId, sourceCaseId)
}

data class NotifyRequest(val version: Long, val defenseDays: Int)
data class TextVersionRequest(val version: Long, val text: String)
data class DisciplinaryResolutionRequest(val version: Long, val sanction: Sanction, val reason: String, val appealDays: Int)
data class AppealDecisionRequest(val version: Long, val upheld: Boolean, val decision: String)

data class SurveyRequest(val title: String, val description: String? = null, val questions: List<SurveyQuestion>, val orgUnitIds: List<UUID> = emptyList(), val minGroupSize: Int) {
    fun toCommand() = SurveyCommand(title, description, questions, orgUnitIds, minGroupSize)
}

data class SurveyAnswerRequest(val answers: Map<String, String>)
data class RecognitionRequest(val toEmployeeId: UUID, val category: String, val message: String, val isPublic: Boolean = true)

data class EventRequest(val kind: EventKind, val title: String, val description: String? = null, val startsAt: Instant, val endsAt: Instant, val location: String? = null, val capacity: Int? = null) {
    fun toCommand() = EventCommand(kind, title, description, startsAt, endsAt, location, capacity)
}

data class EventStatusRequest(val version: Long, val status: EventStatus)
