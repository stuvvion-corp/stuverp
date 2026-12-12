package org.stuvvion.stuverp.core.model.hr.recruitment

import org.stuvvion.stuverp.core.model.hr.employee.IdType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Competencia exigida por el perfil (nivel 1–5). */
data class RequiredCompetency(val name: String, val minLevel: Int)

/** Competencia declarada o evaluada del candidato (nivel 1–5). */
data class CandidateCompetency(val name: String, val level: Int)

enum class RequisitionStatus { DRAFT, PENDING_APPROVAL, APPROVED, REJECTED, CANCELLED }

/** Solicitud de vacante: justificación, presupuesto salarial y doble aprobación (área y presupuesto). */
data class JobRequisition(
    val id: UUID,
    val tenantId: UUID,
    val positionId: UUID,
    val orgUnitId: UUID,
    val openings: Int,
    val justification: String,
    val contractType: String,
    val salaryMin: BigDecimal,
    val salaryMax: BigDecimal,
    val competencies: List<RequiredCompetency>,
    val status: RequisitionStatus,
    val areaApprovedBy: UUID?,
    val areaApprovedAt: Instant?,
    val budgetApprovedBy: UUID?,
    val budgetApprovedAt: Instant?,
    val decisionComment: String?,
    val requestedBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "positionId" to positionId.toString(), "openings" to openings, "contractType" to contractType,
        "salaryMin" to salaryMin.toPlainString(), "salaryMax" to salaryMax.toPlainString(), "status" to status.name,
        "areaApprovedBy" to areaApprovedBy?.toString(), "budgetApprovedBy" to budgetApprovedBy?.toString(), "version" to version,
    )
}

enum class ApprovalStep { AREA, BUDGET }

enum class VacancyStatus { OPEN, ON_HOLD, CLOSED, FILLED }

data class Vacancy(
    val id: UUID,
    val tenantId: UUID,
    val requisitionId: UUID,
    val positionId: UUID,
    val orgUnitId: UUID,
    val title: String,
    val description: String?,
    val requirements: String?,
    val openings: Int,
    val filled: Int,
    val contractType: String,
    val published: Boolean,
    val closesOn: LocalDate?,
    val status: VacancyStatus,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/** Clase de etapa: las fijas tienen semántica (OFFER habilita ofertas; HIRED/DISCARDED son terminales y no se asignan a mano). */
enum class StageKind { APPLIED, SCREENING, ASSESSMENT, INTERVIEW, VALIDATION, OFFER, HIRED, DISCARDED, CUSTOM }

data class PipelineStage(
    val id: UUID,
    val tenantId: UUID,
    val code: String,
    val name: String,
    val kind: StageKind,
    val position: Int,
    val active: Boolean,
)

/** Postulante: base histórica con consentimiento de tratamiento de datos y plazo de conservación. */
data class Candidate(
    val id: UUID,
    val tenantId: UUID,
    val firstName: String,
    val lastName: String,
    val idType: IdType?,
    val idNumber: String?,
    val email: String?,
    val phone: String?,
    val source: String,
    val summary: String?,
    val competencies: List<CandidateCompetency>,
    val consentAt: Instant,
    val consentVersion: String,
    val retentionUntil: LocalDate,
    val anonymized: Boolean,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

enum class CandidateDocumentKind { CV, CERTIFICATE, OTHER }

data class CandidateDocument(
    val id: UUID,
    val tenantId: UUID,
    val candidateId: UUID,
    val kind: CandidateDocumentKind,
    val fileName: String,
    val contentType: String,
    val sizeBytes: Long,
    val sha256: String,
    val storageKey: String,
    val uploadedBy: UUID,
    val uploadedAt: Instant,
)

enum class ApplicationStatus { ACTIVE, HIRED, DISCARDED, WITHDRAWN }

data class JobApplication(
    val id: UUID,
    val tenantId: UUID,
    val vacancyId: UUID,
    val candidateId: UUID,
    val stageId: UUID,
    val status: ApplicationStatus,
    val source: String,
    val closeReason: String?,
    val employeeId: UUID?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/** Historial del pipeline (visible a reclutadores; la auditoría general guarda además el actor y el detalle). */
data class ApplicationEvent(
    val id: UUID,
    val tenantId: UUID,
    val applicationId: UUID,
    val fromStageId: UUID?,
    val toStageId: UUID,
    val action: String,
    val comment: String?,
    val actorId: UUID,
    val at: Instant,
)

enum class EvaluationKind { SCREENING, TECHNICAL, PSYCHOMETRIC, INTERVIEW, COMPETENCY, REFERENCE, NOTE }

/** Evaluación humana: puntaje 0–100 y/o matriz de criterios 1–5. Las psicométricas exigen justificación. */
data class Evaluation(
    val id: UUID,
    val tenantId: UUID,
    val applicationId: UUID,
    val kind: EvaluationKind,
    val score: BigDecimal?,
    val criteria: Map<String, Int>,
    val comments: String?,
    val justification: String?,
    val evaluatorId: UUID,
    val createdAt: Instant,
)

enum class OfferStatus { PENDING_APPROVAL, APPROVED, REJECTED, ACCEPTED, DECLINED, WITHDRAWN }

data class JobOffer(
    val id: UUID,
    val tenantId: UUID,
    val applicationId: UUID,
    val salary: BigDecimal,
    val startDate: LocalDate,
    val managerId: UUID?,
    val conditions: String?,
    val status: OfferStatus,
    val createdBy: UUID,
    val decidedBy: UUID?,
    val decidedAt: Instant?,
    val comment: String?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "applicationId" to applicationId.toString(), "salary" to salary.toPlainString(), "startDate" to startDate.toString(),
        "managerId" to managerId?.toString(), "status" to status.name, "decidedBy" to decidedBy?.toString(), "version" to version,
    )
}

/** Comparación determinista candidato ↔ perfil: apoyo a la decisión humana, no la sustituye. */
data class ProfileMatch(val score: Int, val met: List<String>, val gaps: List<CompetencyGap>)

data class CompetencyGap(val name: String, val required: Int, val actual: Int)

object ProfileMatcher {
    fun match(required: List<RequiredCompetency>, actual: List<CandidateCompetency>): ProfileMatch {
        if (required.isEmpty()) return ProfileMatch(100, emptyList(), emptyList())
        val levels = actual.associate { it.name.trim().lowercase() to it.level }
        var sum = 0.0
        val met = mutableListOf<String>()
        val gaps = mutableListOf<CompetencyGap>()
        required.forEach { r ->
            val lvl = levels[r.name.trim().lowercase()] ?: 0
            sum += minOf(lvl, r.minLevel).toDouble() / r.minLevel
            if (lvl >= r.minLevel) met += r.name else gaps += CompetencyGap(r.name, r.minLevel, lvl)
        }
        return ProfileMatch(Math.round(sum / required.size * 100).toInt(), met, gaps)
    }
}
