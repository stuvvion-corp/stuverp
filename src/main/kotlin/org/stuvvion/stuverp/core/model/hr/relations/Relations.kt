package org.stuvvion.stuverp.core.model.hr.relations

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

// ======================= Publicaciones institucionales =======================

/** Circulares, memorandos y comunicados; reglamentos, políticas, manuales y procedimientos (versionados por código). */
enum class PublicationType(val normative: Boolean) {
    CIRCULAR(false), MEMO(false), ANNOUNCEMENT(false),
    POLICY(true), REGULATION(true), MANUAL(true), PROCEDURE(true),
}

enum class PublicationStatus { DRAFT, PUBLISHED, ARCHIVED }

/** Destinatarios: toda la organización, unidades (incluye subunidades) o colaboradores puntuales. */
enum class AudienceKind { ALL, ORG_UNITS, EMPLOYEES }

data class Publication(
    val id: UUID,
    val tenantId: UUID,
    val type: PublicationType,
    /** Código estable del documento; las versiones de un documento normativo comparten código. */
    val code: String,
    val versionNo: Int,
    val title: String,
    val body: String,
    val audienceKind: AudienceKind,
    val audienceIds: List<UUID>,
    val requiresAck: Boolean,
    val effectiveDate: LocalDate,
    val status: PublicationStatus,
    val createdBy: UUID,
    val publishedBy: UUID?,
    val publishedAt: Instant?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "type" to type.name, "code" to code, "versionNo" to versionNo, "title" to title, "audience" to audienceKind.name,
        "audienceSize" to audienceIds.size, "requiresAck" to requiresAck, "effectiveDate" to effectiveDate.toString(), "status" to status.name, "version" to version,
    )
}

data class Acknowledgement(val publicationId: UUID, val employeeId: UUID, val acknowledgedAt: Instant)

// ======================= Comités y actas =======================

enum class CommitteeRole { CHAIR, SECRETARY, MEMBER }

data class CommitteeMember(val employeeId: UUID, val role: CommitteeRole)

data class Committee(
    val id: UUID,
    val tenantId: UUID,
    val name: String,
    val purpose: String?,
    val members: List<CommitteeMember>,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

enum class MinutesStatus { DRAFT, APPROVED }

data class Agreement(val description: String, val responsibleId: UUID?, val dueDate: LocalDate?)

/** Acta de reunión. Aprobada, es inmutable. */
data class MeetingMinutes(
    val id: UUID,
    val tenantId: UUID,
    val committeeId: UUID?,
    val title: String,
    val meetingDate: LocalDate,
    val attendees: List<UUID>,
    val agenda: String,
    val discussion: String?,
    val agreements: List<Agreement>,
    val status: MinutesStatus,
    val createdBy: UUID,
    val approvedBy: UUID?,
    val approvedAt: Instant?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

// ======================= Solicitudes institucionales =======================

/** Quién aprueba cada paso: el jefe directo del solicitante o RR. HH. (`INSTITUTIONAL_WRITE`). */
enum class ApproverKind { DIRECT_MANAGER, HR }

data class RequestType(
    val id: UUID,
    val tenantId: UUID,
    val code: String,
    val name: String,
    val description: String?,
    val steps: List<ApproverKind>,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

enum class RequestStatus { PENDING, APPROVED, REJECTED, CANCELLED }

data class RequestDecision(val step: Int, val approver: ApproverKind, val decidedBy: UUID, val approved: Boolean, val comment: String?, val decidedAt: Instant)

data class InstitutionalRequest(
    val id: UUID,
    val tenantId: UUID,
    val typeId: UUID,
    val employeeId: UUID,
    val subject: String,
    val detail: String,
    /** Pasos copiados del tipo al crear (cambios posteriores del tipo no alteran solicitudes en curso). */
    val steps: List<ApproverKind>,
    val currentStep: Int,
    val decisions: List<RequestDecision>,
    val status: RequestStatus,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

// ======================= Denuncias, investigaciones y conflictos =======================

enum class ReportCategory { HARASSMENT, DISCRIMINATION, VIOLENCE, FRAUD, SAFETY, ETHICS, INTERPERSONAL_CONFLICT, OTHER }

enum class CaseStatus { RECEIVED, INVESTIGATING, RESOLVED, DISMISSED }

/**
 * Denuncia o reporte confidencial. Si es anónima no se guarda quién la presentó (ni en la auditoría): el seguimiento se hace con
 * código + clave (solo se guarda su SHA-256). El contenido solo lo ven `CASE_MANAGE` y los investigadores asignados.
 */
data class ConfidentialCase(
    val id: UUID,
    val tenantId: UUID,
    val trackingCode: String,
    val accessKeyHash: String,
    val category: ReportCategory,
    val description: String,
    val anonymous: Boolean,
    val reporterEmployeeId: UUID?,
    val involvedEmployeeIds: List<UUID>,
    val investigatorUserIds: List<UUID>,
    val status: CaseStatus,
    val resolution: String?,
    val resolvedBy: UUID?,
    val resolvedAt: Instant?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    /** Sin descripción ni identidad del denunciante. */
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "trackingCode" to trackingCode, "category" to category.name, "anonymous" to anonymous, "involved" to involvedEmployeeIds.size,
        "investigators" to investigatorUserIds.size, "status" to status.name, "version" to version,
    )
}

enum class EntryKind { NOTE, INTERVIEW, EVIDENCE, MEDIATION, MESSAGE_TO_REPORTER, MESSAGE_FROM_REPORTER, STATUS_CHANGE, NOTIFICATION, DEFENSE, RESOLUTION, APPEAL, APPEAL_DECISION }

enum class CaseKind { CONFIDENTIAL, DISCIPLINARY }

/** Registro de actuaciones: append-only. `authorId` null = denunciante anónimo. */
data class CaseEntry(
    val id: UUID,
    val tenantId: UUID,
    val caseKind: CaseKind,
    val caseId: UUID,
    val kind: EntryKind,
    val text: String,
    val authorId: UUID?,
    val visibleToEmployee: Boolean,
    val createdAt: Instant,
)

// ======================= Procesos disciplinarios =======================

enum class FaultSeverity { MINOR, SERIOUS, VERY_SERIOUS }

/** Medidas posibles. `TERMINATION_REQUEST` no desvincula: solo deja constancia para iniciar el trámite legal correspondiente por una persona. */
enum class Sanction { NONE, VERBAL_WARNING, WRITTEN_WARNING, FINE, SUSPENSION, TERMINATION_REQUEST }

enum class DisciplinaryStatus { OPENED, NOTIFIED, DEFENSE_SUBMITTED, RESOLVED, APPEALED, CLOSED, CANCELLED }

data class DisciplinaryCase(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val facts: String,
    val severity: FaultSeverity,
    /** Reglamento/política infringida (publicación normativa). */
    val regulationId: UUID?,
    val sourceCaseId: UUID?,
    val status: DisciplinaryStatus,
    val openedBy: UUID,
    val notifiedAt: Instant?,
    val defenseDeadline: LocalDate?,
    val defense: String?,
    val defenseAt: Instant?,
    val sanction: Sanction?,
    val resolutionReason: String?,
    val resolvedBy: UUID?,
    val resolvedAt: Instant?,
    val appealDeadline: LocalDate?,
    val appeal: String?,
    val appealDecision: String?,
    val appealUpheld: Boolean?,
    val appealDecidedBy: UUID?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "employeeId" to employeeId.toString(), "severity" to severity.name, "status" to status.name, "defenseDeadline" to defenseDeadline?.toString(),
        "sanction" to sanction?.name, "appealDeadline" to appealDeadline?.toString(), "appealUpheld" to appealUpheld, "version" to version,
    )
}

// ======================= Clima laboral =======================

enum class QuestionType { LIKERT_5, TEXT }

data class SurveyQuestion(val id: String, val text: String, val type: QuestionType)

enum class SurveyStatus { DRAFT, OPEN, CLOSED }

data class ClimateSurvey(
    val id: UUID,
    val tenantId: UUID,
    val title: String,
    val description: String?,
    val questions: List<SurveyQuestion>,
    /** Unidades destinatarias (vacío = toda la organización). */
    val orgUnitIds: List<UUID>,
    /** Tamaño mínimo de grupo para mostrar resultados (anonimato). */
    val minGroupSize: Int,
    val status: SurveyStatus,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/** Respuesta anónima: sin colaborador ni hora; solo la unidad para cortes con grupo mínimo. */
data class SurveyAnswerSet(val id: UUID, val tenantId: UUID, val surveyId: UUID, val orgUnitId: UUID?, val answers: Map<String, String>)

// ======================= Reconocimientos y eventos =======================

data class Recognition(
    val id: UUID,
    val tenantId: UUID,
    val fromEmployeeId: UUID,
    val toEmployeeId: UUID,
    val category: String,
    val message: String,
    val isPublic: Boolean,
    val createdAt: Instant,
)

enum class EventKind { INSTITUTIONAL, WELLBEING, CELEBRATION, HEALTH, VOLUNTEERING, OTHER }

enum class EventStatus { SCHEDULED, CANCELLED, HELD }

data class InstitutionalEvent(
    val id: UUID,
    val tenantId: UUID,
    val kind: EventKind,
    val title: String,
    val description: String?,
    val startsAt: Instant,
    val endsAt: Instant,
    val location: String?,
    val capacity: Int?,
    val status: EventStatus,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)
