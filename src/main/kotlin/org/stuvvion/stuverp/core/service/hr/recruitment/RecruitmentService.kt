package org.stuvvion.stuverp.core.service.hr.recruitment

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrUnavailableException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.EcuadorIdValidator
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord
import org.stuvvion.stuverp.core.model.hr.employee.IdType
import org.stuvvion.stuverp.core.model.hr.recruitment.*
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService.Companion.DEFAULT_ZONE
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeDocumentService
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeFileService
import org.stuvvion.stuverp.core.service.hr.employee.EmployeePersonalData
import org.stuvvion.stuverp.core.service.hr.employee.HireCommand
import org.stuvvion.stuverp.core.service.hr.employee.UploadedFile
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.normalizeCode
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.requireName
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID

data class RequisitionCommand(
    val positionId: UUID,
    val openings: Int,
    val justification: String,
    val contractType: String,
    val salaryMin: BigDecimal,
    val salaryMax: BigDecimal,
    val competencies: List<RequiredCompetency>,
)

data class VacancyCommand(
    val title: String,
    val description: String?,
    val requirements: String?,
    val openings: Int,
    val closesOn: LocalDate?,
    val published: Boolean,
)

data class CandidateCommand(
    val firstName: String,
    val lastName: String,
    val idType: IdType?,
    val idNumber: String?,
    val email: String?,
    val phone: String?,
    val source: String,
    val summary: String?,
    val competencies: List<CandidateCompetency>,
)

/** Consentimiento explícito del titular (LOPDP): versión del texto aceptado y días de conservación según la política del tenant. */
data class ConsentCommand(val accepted: Boolean, val version: String, val retentionDays: Int)

data class EvaluationCommand(
    val kind: EvaluationKind,
    val score: BigDecimal?,
    val criteria: Map<String, Int>,
    val comments: String?,
    val justification: String?,
)

data class OfferCommand(val salary: BigDecimal, val startDate: LocalDate, val managerId: UUID?, val conditions: String?)

data class VacancyView(val vacancy: Vacancy, val competencies: List<RequiredCompetency>)

data class ApplicationSummary(
    val application: JobApplication,
    val candidateName: String,
    val stage: PipelineStage,
    val match: ProfileMatch,
)

data class ApplicationDetail(
    val application: JobApplication,
    val candidate: Candidate,
    val stage: PipelineStage,
    val match: ProfileMatch,
    val events: List<ApplicationEvent>,
    val evaluations: List<Evaluation>,
    /** Solo con COMPENSATION_READ (contienen la remuneración ofrecida). */
    val offers: List<JobOffer>?,
)

data class ImportRow(val candidate: CandidateCommand, val consent: ConsentCommand)
data class ImportResult(val row: Int, val candidateId: UUID?, val applicationId: UUID?, val error: String?)

data class HireResult(val application: JobApplication, val employee: EmployeeRecord)

data class PortalVacancy(val id: UUID, val title: String, val description: String?, val requirements: String?, val contractType: String, val closesOn: LocalDate?)

data class PortalReceipt(val reference: UUID, val vacancyTitle: String)

data class CandidateFile(val fileName: String, val contentType: String, val sha256: String, val bytes: ByteArray)

/**
 * ATS (sección 4.2): solicitudes de vacante con doble aprobación (área y presupuesto, segregadas), vacantes, pipeline configurable,
 * base histórica de candidatos con consentimiento y plazo de conservación (anonimización), hojas de vida verificadas por SHA-256,
 * evaluaciones humanas, ofertas con aprobación y contratación que crea el expediente del trabajador. La comparación con el perfil
 * es determinista y solo orienta; ninguna decisión se toma automáticamente.
 */
@Service
class RecruitmentService(
    private val access: HrAccessService,
    private val org: OrgStructureRepositoryPort,
    private val repo: HrRecruitmentRepositoryPort,
    private val storage: DocumentStoragePort,
    private val employees: EmployeeFileService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Solicitudes de vacante ----------------

    suspend fun createRequisition(cmd: RequisitionCommand): JobRequisition {
        val actor = requireCompensation(HrPermission.RECRUITMENT_WRITE)
        val c = validateRequisition(cmd)
        return uow.inTransaction {
            val position = org.findPosition(actor.tenantId, c.positionId) ?: throw HrValidationException("Cargo ${c.positionId} no existe")
            if (!position.active) throw HrValidationException("El cargo ${position.code} está inactivo")
            val ts = now()
            val r = JobRequisition(UUID.randomUUID(), actor.tenantId, position.id, position.orgUnitId, c.openings, c.justification, c.contractType,
                c.salaryMin, c.salaryMax, c.competencies, RequisitionStatus.DRAFT, null, null, null, null, null, actor.userId, 0, ts, ts)
            repo.insertRequisition(r)
            audit.record(event(actor, "REQUISITION_CREATED", r.id, null, r.auditSnapshot(), ENTITY_REQUISITION))
            r
        }
    }

    suspend fun updateRequisition(id: UUID, expectedVersion: Long, cmd: RequisitionCommand): JobRequisition {
        val actor = requireCompensation(HrPermission.RECRUITMENT_WRITE)
        val c = validateRequisition(cmd)
        return uow.inTransaction {
            val r = loadRequisition(actor, id)
            if (r.status != RequisitionStatus.DRAFT) throw HrConflictException("Solo se edita una solicitud en borrador")
            if (c.positionId != r.positionId) throw HrValidationException("El cargo de la solicitud no puede cambiar")
            val saved = repo.updateRequisition(r.copy(openings = c.openings, justification = c.justification, contractType = c.contractType,
                salaryMin = c.salaryMin, salaryMax = c.salaryMax, competencies = c.competencies, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "REQUISITION_UPDATED", id, r.auditSnapshot(), saved.auditSnapshot(), ENTITY_REQUISITION))
            saved
        }
    }

    suspend fun submitRequisition(id: UUID, expectedVersion: Long): JobRequisition =
        transition(id, expectedVersion, HrPermission.RECRUITMENT_WRITE, "REQUISITION_SUBMITTED", null) { r, _ ->
            if (r.status != RequisitionStatus.DRAFT) throw HrConflictException("La solicitud no está en borrador")
            r.copy(status = RequisitionStatus.PENDING_APPROVAL)
        }

    /**
     * Aprobación de un paso (AREA o BUDGET). Quien solicita no aprueba, y los dos pasos los aprueban personas distintas
     * (OWNER exento). El paso presupuestario exige además ver remuneraciones.
     */
    suspend fun approveRequisition(id: UUID, expectedVersion: Long, step: ApprovalStep, comment: String?): JobRequisition =
        transition(id, expectedVersion, HrPermission.RECRUITMENT_APPROVE, "REQUISITION_${step}_APPROVED", comment) { r, actor ->
            if (r.status != RequisitionStatus.PENDING_APPROVAL) throw HrConflictException("La solicitud no está pendiente de aprobación")
            if (!actor.isOwner && r.requestedBy == actor.userId) throw HrForbiddenException("Quien solicita la vacante no puede aprobarla")
            val ts = now()
            val next = when (step) {
                ApprovalStep.AREA -> {
                    if (r.areaApprovedBy != null) throw HrConflictException("El área ya aprobó")
                    if (!actor.isOwner && r.budgetApprovedBy == actor.userId) throw HrForbiddenException("La aprobación de área y la presupuestaria deben ser de personas distintas")
                    r.copy(areaApprovedBy = actor.userId, areaApprovedAt = ts)
                }
                ApprovalStep.BUDGET -> {
                    if (!actor.can(HrPermission.COMPENSATION_READ)) throw HrForbiddenException("Permiso requerido: ${HrPermission.COMPENSATION_READ}")
                    if (r.budgetApprovedBy != null) throw HrConflictException("El presupuesto ya fue aprobado")
                    if (!actor.isOwner && r.areaApprovedBy == actor.userId) throw HrForbiddenException("La aprobación de área y la presupuestaria deben ser de personas distintas")
                    r.copy(budgetApprovedBy = actor.userId, budgetApprovedAt = ts)
                }
            }
            if (next.areaApprovedBy != null && next.budgetApprovedBy != null) next.copy(status = RequisitionStatus.APPROVED, decisionComment = comment) else next
        }

    suspend fun rejectRequisition(id: UUID, expectedVersion: Long, comment: String): JobRequisition {
        val why = requireText(comment, "comment")
        return transition(id, expectedVersion, HrPermission.RECRUITMENT_APPROVE, "REQUISITION_REJECTED", why) { r, actor ->
            if (r.status != RequisitionStatus.PENDING_APPROVAL) throw HrConflictException("La solicitud no está pendiente de aprobación")
            if (!actor.isOwner && r.requestedBy == actor.userId) throw HrForbiddenException("Quien solicita la vacante no puede decidirla")
            r.copy(status = RequisitionStatus.REJECTED, decisionComment = why)
        }
    }

    suspend fun cancelRequisition(id: UUID, expectedVersion: Long, comment: String): JobRequisition {
        val why = requireText(comment, "comment")
        return transition(id, expectedVersion, HrPermission.RECRUITMENT_WRITE, "REQUISITION_CANCELLED", why) { r, actor ->
            if (r.status !in setOf(RequisitionStatus.DRAFT, RequisitionStatus.PENDING_APPROVAL, RequisitionStatus.APPROVED))
                throw HrConflictException("La solicitud ya está cerrada (${r.status})")
            if (repo.openingsCommitted(actor.tenantId, r.id) > 0) throw HrConflictException("La solicitud tiene vacantes creadas; ciérrelas primero")
            r.copy(status = RequisitionStatus.CANCELLED, decisionComment = why)
        }
    }

    suspend fun requisitions(status: RequisitionStatus?): List<JobRequisition> {
        val actor = requireCompensation(HrPermission.RECRUITMENT_READ, write = false)
        return repo.listRequisitions(actor.tenantId, status)
    }

    suspend fun requisition(id: UUID): JobRequisition {
        val actor = requireCompensation(HrPermission.RECRUITMENT_READ, write = false)
        return loadRequisition(actor, id)
    }

    // ---------------- Vacantes ----------------

    suspend fun createVacancy(requisitionId: UUID, cmd: VacancyCommand): VacancyView {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val c = validateVacancy(cmd)
        return uow.inTransaction {
            val r = loadRequisition(actor, requisitionId)
            if (r.status != RequisitionStatus.APPROVED) throw HrConflictException("La solicitud no está aprobada")
            val committed = repo.openingsCommitted(actor.tenantId, r.id)
            if (committed + c.openings > r.openings) throw HrValidationException("Supera las plazas aprobadas (${r.openings - committed} disponibles)")
            val ts = now()
            val v = Vacancy(UUID.randomUUID(), actor.tenantId, r.id, r.positionId, r.orgUnitId, c.title, c.description, c.requirements, c.openings, 0,
                r.contractType, c.published, c.closesOn, VacancyStatus.OPEN, actor.userId, 0, ts, ts)
            repo.insertVacancy(v)
            audit.record(event(actor, "VACANCY_CREATED", v.id, null, vacancySnapshot(v), ENTITY_VACANCY))
            VacancyView(v, r.competencies)
        }
    }

    /** Edita textos/publicación y cambia estado entre OPEN, ON_HOLD y CLOSED. FILLED es terminal. */
    suspend fun updateVacancy(id: UUID, expectedVersion: Long, cmd: VacancyCommand, status: VacancyStatus): VacancyView {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val c = validateVacancy(cmd)
        if (status == VacancyStatus.FILLED) throw HrValidationException("FILLED se asigna al completar las contrataciones")
        return uow.inTransaction {
            val v = loadVacancy(actor, id)
            if (v.status == VacancyStatus.FILLED || v.status == VacancyStatus.CLOSED && status != VacancyStatus.CLOSED)
                throw HrConflictException("La vacante está cerrada (${v.status})")
            if (c.openings < v.filled) throw HrValidationException("No puede haber menos plazas que contrataciones (${v.filled})")
            val r = loadRequisition(actor, v.requisitionId)
            if (repo.openingsCommitted(actor.tenantId, r.id) - v.openings + c.openings > r.openings) throw HrValidationException("Supera las plazas aprobadas")
            if (status == VacancyStatus.CLOSED && repo.applicationsByVacancy(actor.tenantId, id).any { it.status == ApplicationStatus.ACTIVE })
                throw HrConflictException("Hay postulaciones activas: descártelas o contrate antes de cerrar")
            val saved = repo.updateVacancy(v.copy(title = c.title, description = c.description, requirements = c.requirements, openings = c.openings,
                closesOn = c.closesOn, published = c.published && status == VacancyStatus.OPEN, status = status, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "VACANCY_UPDATED", id, vacancySnapshot(v), vacancySnapshot(saved), ENTITY_VACANCY))
            VacancyView(saved, r.competencies)
        }
    }

    suspend fun vacancies(status: VacancyStatus?): List<Vacancy> {
        val actor = access.require(HrPermission.RECRUITMENT_READ)
        return repo.listVacancies(actor.tenantId, status)
    }

    suspend fun vacancy(id: UUID): VacancyView {
        val actor = access.require(HrPermission.RECRUITMENT_READ)
        val v = loadVacancy(actor, id)
        return VacancyView(v, loadRequisition(actor, v.requisitionId).competencies)
    }

    // ---------------- Pipeline ----------------

    /** Etapas del tenant; la primera consulta crea el flujo base (Postulación → … → Contratación / Descartado). */
    suspend fun stages(): List<PipelineStage> {
        val actor = access.require(HrPermission.RECRUITMENT_READ)
        return ensureStages(actor)
    }

    suspend fun addStage(code: String, name: String, position: Int): PipelineStage {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val c = normalizeCode(code)
        if (position !in 1..10_000) throw HrValidationException("position debe estar entre 1 y 10000")
        return uow.inTransaction {
            val all = ensureStages(actor)
            if (all.any { it.code == c }) throw HrConflictException("Ya existe la etapa $c")
            if (all.size >= 30) throw HrValidationException("Máximo 30 etapas")
            val s = PipelineStage(UUID.randomUUID(), actor.tenantId, c, requireName(name, "name"), StageKind.CUSTOM, position, true)
            repo.insertStage(s)
            audit.record(event(actor, "STAGE_CREATED", s.id, null, mapOf("code" to c, "name" to s.name, "position" to position), ENTITY_STAGE))
            s
        }
    }

    /** Renombra/reordena; solo las etapas propias (CUSTOM) se desactivan. */
    suspend fun updateStage(id: UUID, name: String, position: Int, active: Boolean): PipelineStage {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        if (position !in 1..10_000) throw HrValidationException("position debe estar entre 1 y 10000")
        return uow.inTransaction {
            val s = ensureStages(actor).firstOrNull { it.id == id } ?: throw HrNotFoundException("Etapa $id no existe")
            if (!active && s.kind != StageKind.CUSTOM) throw HrValidationException("Las etapas base no se desactivan")
            val saved = s.copy(name = requireName(name, "name"), position = position, active = active)
            repo.updateStage(saved)
            audit.record(event(actor, "STAGE_UPDATED", id, mapOf("name" to s.name, "position" to s.position, "active" to s.active),
                mapOf("name" to saved.name, "position" to saved.position, "active" to saved.active), ENTITY_STAGE))
            saved
        }
    }

    // ---------------- Candidatos ----------------

    suspend fun registerCandidate(cmd: CandidateCommand, consent: ConsentCommand): Candidate {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val c = validateCandidate(cmd)
        val (consentVersion, retention) = validateConsent(consent)
        return uow.inTransaction { insertCandidate(actor, c, consentVersion, retention) }
    }

    suspend fun updateCandidate(id: UUID, expectedVersion: Long, cmd: CandidateCommand): Candidate {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val c = validateCandidate(cmd)
        return uow.inTransaction {
            val cur = loadCandidate(actor, id)
            if (cur.anonymized) throw HrConflictException("El candidato fue anonimizado")
            c.idNumber?.let { n -> repo.candidateByIdNumber(actor.tenantId, n)?.takeIf { it.id != id }?.let { throw HrConflictException("Ya existe un candidato con identificación $n") } }
            val saved = repo.updateCandidate(cur.copy(firstName = c.firstName, lastName = c.lastName, idType = c.idType, idNumber = c.idNumber,
                email = c.email, phone = c.phone, source = c.source, summary = c.summary, competencies = c.competencies, updatedAt = now()), expectedVersion)
                ?: conflict()
            audit.record(event(actor, "CANDIDATE_UPDATED", id, null, mapOf("version" to saved.version), ENTITY_CANDIDATE))
            saved
        }
    }

    suspend fun candidate(id: UUID): Candidate {
        val actor = access.require(HrPermission.RECRUITMENT_READ)
        return loadCandidate(actor, id)
    }

    suspend fun searchCandidates(text: String?, limit: Int, offset: Int): List<Candidate> {
        val actor = access.require(HrPermission.RECRUITMENT_READ)
        if (limit !in 1..200 || offset < 0) throw HrValidationException("limit 1–200 y offset ≥ 0")
        return repo.searchCandidates(actor.tenantId, optionalText(text, "search", 100), limit, offset)
    }

    /** Hoja de vida u otro soporte (PDF/PNG/JPEG validados por firma de bytes). Se guarda el objeto y luego el registro (con compensación). */
    suspend fun uploadDocument(candidateId: UUID, kind: CandidateDocumentKind, file: UploadedFile): CandidateDocument {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        return storeDocument(actor, candidateId, kind, file)
    }

    private suspend fun storeDocument(actor: HrActor, candidateId: UUID, kind: CandidateDocumentKind, file: UploadedFile): CandidateDocument {
        val f = EmployeeDocumentService.validateFile(file)
        val cand = loadCandidate(actor, candidateId)
        if (cand.anonymized) throw HrConflictException("El candidato fue anonimizado")
        if (repo.candidateDocuments(actor.tenantId, candidateId).size >= 20) throw HrValidationException("Máximo 20 documentos por candidato")
        val id = UUID.randomUUID()
        val d = CandidateDocument(id, actor.tenantId, candidateId, kind, f.fileName, f.contentType, f.bytes.size.toLong(),
            EmployeeDocumentService.sha256Hex(f.bytes), "hr/${actor.tenantId}/candidates/$candidateId/$id", actor.userId, now())
        try {
            storage.put(d.storageKey, d.contentType, f.bytes, d.sha256)
        } catch (e: HrUnavailableException) { throw e } catch (e: Exception) {
            throw HrUnavailableException("Almacenamiento de documentos no disponible", e)
        }
        try {
            uow.inTransaction {
                repo.insertCandidateDocument(d)
                audit.record(event(actor, "CANDIDATE_DOCUMENT_UPLOADED", candidateId, null,
                    mapOf("documentId" to id.toString(), "kind" to kind.name, "sha256" to d.sha256), ENTITY_CANDIDATE))
            }
        } catch (e: Throwable) {
            runCatching { storage.delete(d.storageKey) }
            throw e
        }
        return d
    }

    suspend fun documents(candidateId: UUID): List<CandidateDocument> {
        val actor = access.require(HrPermission.RECRUITMENT_READ)
        loadCandidate(actor, candidateId)
        return repo.candidateDocuments(actor.tenantId, candidateId)
    }

    suspend fun download(candidateId: UUID, documentId: UUID): CandidateFile {
        val actor = access.require(HrPermission.RECRUITMENT_READ)
        val d = repo.candidateDocuments(actor.tenantId, candidateId).firstOrNull { it.id == documentId } ?: throw HrNotFoundException("Documento $documentId no existe")
        val bytes = try { storage.get(d.storageKey) } catch (e: Exception) { throw HrUnavailableException("Almacenamiento de documentos no disponible", e) }
        val ok = EmployeeDocumentService.sha256Hex(bytes) == d.sha256
        audit.record(event(actor, if (ok) "CANDIDATE_DOCUMENT_DOWNLOADED" else "CANDIDATE_DOCUMENT_INTEGRITY_FAILED", candidateId, null,
            mapOf("documentId" to documentId.toString()), ENTITY_CANDIDATE))
        if (!ok) throw HrConflictException("Integridad del documento comprometida")
        return CandidateFile(d.fileName, d.contentType, d.sha256, bytes)
    }

    /** Derecho de supresión / fin del plazo de conservación: borra datos personales y documentos; conserva el historial sin identificar. */
    suspend fun anonymize(candidateId: UUID, reason: String): Candidate {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val why = requireText(reason, "reason")
        return anonymizeInternal(actor, loadCandidate(actor, candidateId), why)
    }

    /** Anonimiza a los candidatos cuyo plazo de conservación venció y que no tienen postulaciones activas. */
    suspend fun purgeExpired(): Int {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        var n = 0
        repo.candidatesExpiredBy(actor.tenantId, today()).forEach { c ->
            if (repo.applicationsByCandidate(actor.tenantId, c.id).none { it.status == ApplicationStatus.ACTIVE }) {
                anonymizeInternal(actor, c, "Plazo de conservación vencido"); n++
            }
        }
        return n
    }

    // ---------------- Postulaciones ----------------

    suspend fun apply(vacancyId: UUID, candidateId: UUID, source: String?): JobApplication {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val src = source?.let { normalizeCode(it) }
        return uow.inTransaction { applyInternal(actor, vacancyId, loadCandidate(actor, candidateId), src) }
    }

    /** Importación de postulaciones (≤200 filas): reutiliza el candidato por identificación o lo registra; cada fila es independiente. */
    suspend fun importApplications(vacancyId: UUID, rows: List<ImportRow>): List<ImportResult> {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        if (rows.isEmpty() || rows.size > 200) throw HrValidationException("Entre 1 y 200 filas")
        loadVacancy(actor, vacancyId)
        return rows.mapIndexed { i, row ->
            try {
                val c = validateCandidate(row.candidate)
                val (cv, retention) = validateConsent(row.consent)
                uow.inTransaction {
                    val cand = c.idNumber?.let { repo.candidateByIdNumber(actor.tenantId, it) }?.takeIf { !it.anonymized }
                        ?: insertCandidate(actor, c, cv, retention)
                    val app = applyInternal(actor, vacancyId, cand, c.source)
                    ImportResult(i + 1, cand.id, app.id, null)
                }
            } catch (e: HrValidationException) { ImportResult(i + 1, null, null, e.message) } catch (e: HrConflictException) { ImportResult(i + 1, null, null, e.message) }
        }
    }

    suspend fun moveStage(applicationId: UUID, expectedVersion: Long, stageId: UUID, comment: String?): JobApplication {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val note = optionalText(comment, "comment", 2000)
        return uow.inTransaction {
            val a = loadActive(actor, applicationId)
            val target = ensureStages(actor).firstOrNull { it.id == stageId && it.active } ?: throw HrValidationException("Etapa $stageId no existe o está inactiva")
            if (target.kind == StageKind.HIRED || target.kind == StageKind.DISCARDED) throw HrValidationException("Use contratar o descartar")
            if (target.id == a.stageId) return@inTransaction a
            val saved = repo.updateApplication(a.copy(stageId = target.id, updatedAt = now()), expectedVersion) ?: conflict()
            record(actor, a, target.id, "MOVED", note)
            saved
        }
    }

    suspend fun discard(applicationId: UUID, expectedVersion: Long, reason: String): JobApplication =
        close(applicationId, expectedVersion, reason, ApplicationStatus.DISCARDED)

    suspend fun withdraw(applicationId: UUID, expectedVersion: Long, reason: String): JobApplication =
        close(applicationId, expectedVersion, reason, ApplicationStatus.WITHDRAWN)

    suspend fun applications(vacancyId: UUID): List<ApplicationSummary> {
        val actor = access.require(HrPermission.RECRUITMENT_READ)
        val v = loadVacancy(actor, vacancyId)
        val required = loadRequisition(actor, v.requisitionId).competencies
        val stages = ensureStages(actor).associateBy { it.id }
        return repo.applicationsByVacancy(actor.tenantId, vacancyId).map { a ->
            val c = loadCandidate(actor, a.candidateId)
            ApplicationSummary(a, "${c.firstName} ${c.lastName}", stages.getValue(a.stageId), ProfileMatcher.match(required, c.competencies))
        }.sortedWith(compareBy<ApplicationSummary> { it.application.status != ApplicationStatus.ACTIVE }.thenBy { it.stage.position }.thenByDescending { it.match.score })
    }

    suspend fun application(id: UUID): ApplicationDetail {
        val actor = access.require(HrPermission.RECRUITMENT_READ)
        val a = loadApplication(actor, id)
        val v = loadVacancy(actor, a.vacancyId)
        val c = loadCandidate(actor, a.candidateId)
        val stage = ensureStages(actor).first { it.id == a.stageId }
        return ApplicationDetail(a, c, stage, ProfileMatcher.match(loadRequisition(actor, v.requisitionId).competencies, c.competencies),
            repo.events(actor.tenantId, id), repo.evaluations(actor.tenantId, id),
            if (actor.can(HrPermission.COMPENSATION_READ)) repo.offersByApplication(actor.tenantId, id) else null)
    }

    suspend fun candidateApplications(candidateId: UUID): List<JobApplication> {
        val actor = access.require(HrPermission.RECRUITMENT_READ)
        loadCandidate(actor, candidateId)
        return repo.applicationsByCandidate(actor.tenantId, candidateId)
    }

    // ---------------- Evaluaciones ----------------

    suspend fun evaluate(applicationId: UUID, cmd: EvaluationCommand): Evaluation {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        cmd.score?.let { if (it < BigDecimal.ZERO || it > HUNDRED || it.scale() > 2) throw HrValidationException("score debe estar entre 0 y 100 (2 decimales)") }
        if (cmd.criteria.size > 30) throw HrValidationException("Máximo 30 criterios")
        val criteria = cmd.criteria.entries.associate { (k, v) ->
            val key = k.trim()
            if (key.isEmpty() || key.length > 100) throw HrValidationException("Criterio inválido")
            if (v !in 1..5) throw HrValidationException("Cada criterio se califica de 1 a 5")
            key to v
        }
        val comments = optionalText(cmd.comments, "comments", 4000)
        val justification = optionalText(cmd.justification, "justification", 2000)
        if (cmd.kind == EvaluationKind.PSYCHOMETRIC && justification == null)
            throw HrValidationException("Las pruebas psicométricas requieren justificación de su pertinencia para el cargo")
        if (cmd.score == null && criteria.isEmpty() && comments == null) throw HrValidationException("Registre puntaje, criterios u observaciones")
        return uow.inTransaction {
            val a = loadActive(actor, applicationId)
            val e = Evaluation(UUID.randomUUID(), actor.tenantId, a.id, cmd.kind, cmd.score, criteria, comments, justification, actor.userId, now())
            repo.insertEvaluation(e)
            audit.record(event(actor, "APPLICATION_EVALUATED", a.id, null, mapOf("kind" to cmd.kind.name, "score" to cmd.score?.toPlainString(),
                "criteria" to criteria.size), ENTITY_APPLICATION))
            e
        }
    }

    // ---------------- Ofertas y contratación ----------------

    /** Oferta en etapa OFFER, con remuneración dentro del presupuesto aprobado; queda pendiente de aprobación. */
    suspend fun createOffer(applicationId: UUID, cmd: OfferCommand): JobOffer {
        val actor = requireCompensation(HrPermission.RECRUITMENT_WRITE)
        val conditions = optionalText(cmd.conditions, "conditions", 4000)
        if (cmd.salary.scale() > 2 || cmd.salary <= BigDecimal.ZERO) throw HrValidationException("salary inválido")
        if (cmd.startDate.isBefore(today())) throw HrValidationException("startDate no puede ser pasada")
        return uow.inTransaction {
            val a = loadActive(actor, applicationId)
            val stage = ensureStages(actor).first { it.id == a.stageId }
            if (stage.kind != StageKind.OFFER) throw HrConflictException("La postulación debe estar en la etapa de oferta")
            val r = loadRequisition(actor, loadVacancy(actor, a.vacancyId).requisitionId)
            if (cmd.salary < r.salaryMin || cmd.salary > r.salaryMax)
                throw HrValidationException("La remuneración está fuera del presupuesto aprobado (${r.salaryMin.toPlainString()}–${r.salaryMax.toPlainString()})")
            if (repo.offersByApplication(actor.tenantId, a.id).any { it.status in OPEN_OFFERS }) throw HrConflictException("Ya existe una oferta vigente")
            val ts = now()
            val o = JobOffer(UUID.randomUUID(), actor.tenantId, a.id, cmd.salary, cmd.startDate, cmd.managerId, conditions, OfferStatus.PENDING_APPROVAL,
                actor.userId, null, null, null, 0, ts, ts)
            repo.insertOffer(o)
            audit.record(event(actor, "OFFER_CREATED", a.id, null, o.auditSnapshot(), ENTITY_APPLICATION))
            o
        }
    }

    suspend fun decideOffer(offerId: UUID, expectedVersion: Long, approve: Boolean, comment: String?): JobOffer {
        val actor = requireCompensation(HrPermission.RECRUITMENT_APPROVE, write = false)
        val note = optionalText(comment, "comment", 2000)
        if (!approve && note == null) throw HrValidationException("comment es obligatorio al rechazar")
        return offerTransition(actor, offerId, expectedVersion, if (approve) "OFFER_APPROVED" else "OFFER_REJECTED") { o ->
            if (o.status != OfferStatus.PENDING_APPROVAL) throw HrConflictException("La oferta no está pendiente de aprobación")
            if (!actor.isOwner && o.createdBy == actor.userId) throw HrForbiddenException("Quien prepara la oferta no puede aprobarla")
            o.copy(status = if (approve) OfferStatus.APPROVED else OfferStatus.REJECTED, decidedBy = actor.userId, decidedAt = now(), comment = note)
        }
    }

    /** Registra la respuesta del candidato a una oferta aprobada. */
    suspend fun respondOffer(offerId: UUID, expectedVersion: Long, accepted: Boolean, comment: String?): JobOffer {
        val actor = requireCompensation(HrPermission.RECRUITMENT_WRITE)
        val note = optionalText(comment, "comment", 2000)
        return offerTransition(actor, offerId, expectedVersion, if (accepted) "OFFER_ACCEPTED" else "OFFER_DECLINED") { o ->
            if (o.status != OfferStatus.APPROVED) throw HrConflictException("La oferta no está aprobada")
            o.copy(status = if (accepted) OfferStatus.ACCEPTED else OfferStatus.DECLINED, comment = note ?: o.comment)
        }
    }

    suspend fun withdrawOffer(offerId: UUID, expectedVersion: Long, comment: String): JobOffer {
        val actor = requireCompensation(HrPermission.RECRUITMENT_WRITE)
        val why = requireText(comment, "comment")
        return offerTransition(actor, offerId, expectedVersion, "OFFER_WITHDRAWN") { o ->
            if (o.status !in OPEN_OFFERS) throw HrConflictException("La oferta ya está cerrada (${o.status})")
            o.copy(status = OfferStatus.WITHDRAWN, comment = why)
        }
    }

    /**
     * Contratación desde una oferta aceptada: crea el expediente (alta con cargo, unidad, jefe, sueldo y fecha de ingreso de la oferta,
     * con los controles del expediente: identificación válida y única, plaza disponible) y cierra la postulación en la misma transacción.
     */
    suspend fun hire(applicationId: UUID, expectedVersion: Long): HireResult {
        val actor = requireCompensation(HrPermission.RECRUITMENT_WRITE)
        if (!actor.can(HrPermission.EMPLOYEE_WRITE)) throw HrForbiddenException("Permiso requerido: ${HrPermission.EMPLOYEE_WRITE}")
        return uow.inTransaction {
            val a = loadActive(actor, applicationId)
            val offer = repo.offersByApplication(actor.tenantId, a.id).firstOrNull { it.status == OfferStatus.ACCEPTED }
                ?: throw HrConflictException("La postulación no tiene una oferta aceptada")
            val v = loadVacancy(actor, a.vacancyId)
            if (v.status != VacancyStatus.OPEN && v.status != VacancyStatus.ON_HOLD) throw HrConflictException("La vacante está cerrada (${v.status})")
            if (v.filled >= v.openings) throw HrConflictException("La vacante no tiene plazas disponibles")
            val c = loadCandidate(actor, a.candidateId)
            if (c.idType == null || c.idNumber == null) throw HrValidationException("Registre la identificación del candidato antes de contratar")
            val employee = employees.hire(HireCommand(
                EmployeePersonalData(c.idType, c.idNumber, c.firstName, c.lastName, null, c.email, c.phone, null, null, null),
                offer.startDate, v.positionId, offer.managerId, offer.salary, "Ingreso por reclutamiento (vacante ${v.title})",
            ))
            val hiredStage = ensureStages(actor).first { it.kind == StageKind.HIRED }
            val saved = repo.updateApplication(a.copy(status = ApplicationStatus.HIRED, stageId = hiredStage.id, employeeId = employee.id, updatedAt = now()),
                expectedVersion) ?: conflict()
            val filled = v.filled + 1
            repo.updateVacancy(v.copy(filled = filled, status = if (filled >= v.openings) VacancyStatus.FILLED else v.status,
                published = v.published && filled < v.openings, updatedAt = now()), v.version) ?: conflict()
            record(actor, a, hiredStage.id, "HIRED", null)
            audit.record(event(actor, "CANDIDATE_HIRED", a.id, null, mapOf("employeeId" to employee.id.toString(), "vacancyId" to v.id.toString(),
                "offerId" to offer.id.toString()), ENTITY_APPLICATION))
            HireResult(saved, employee)
        }
    }

    // ---------------- Portal de empleo (público) ----------------

    /** Vacantes que el tenant publicó y siguen abiertas; sin datos internos (presupuesto, solicitud, plazas). */
    suspend fun portalVacancies(tenantId: UUID): List<PortalVacancy> =
        repo.listVacancies(tenantId, VacancyStatus.OPEN).filter { it.published && it.filled < it.openings && (it.closesOn == null || !it.closesOn.isBefore(today())) }
            .map { PortalVacancy(it.id, it.title, it.description, it.requirements, it.contractType, it.closesOn) }

    /**
     * Postulación desde el portal, sin sesión: exige consentimiento explícito, reutiliza el candidato por identificación (sin modificarlo,
     * para que nadie altere datos ajenos) y es idempotente: repetir la postulación responde igual y no revela si la persona ya existía.
     */
    suspend fun portalApply(tenantId: UUID, vacancyId: UUID, cmd: CandidateCommand, consent: ConsentCommand, cv: UploadedFile?): PortalReceipt {
        val actor = HrActor(PORTAL_USER, tenantId, emptySet(), false)
        val c = validateCandidate(cmd.copy(source = PORTAL_SOURCE))
        val (consentVersion, retention) = validateConsent(consent)
        val vacancy = repo.findVacancy(tenantId, vacancyId)?.takeIf { it.published && it.status == VacancyStatus.OPEN && it.filled < it.openings &&
            (it.closesOn == null || !it.closesOn.isBefore(today())) } ?: throw HrNotFoundException("La vacante no está disponible")
        val checked = cv?.let { EmployeeDocumentService.validateFile(it) }
        val receipt = PortalReceipt(UUID.randomUUID(), vacancy.title)
        val candidateId = uow.inTransaction {
            val existing = c.idNumber?.let { repo.candidateByIdNumber(tenantId, it) }?.takeIf { !it.anonymized }
            val cand = existing ?: insertCandidate(actor, c, consentVersion, retention)
            try { applyInternal(actor, vacancyId, cand, PORTAL_SOURCE) } catch (_: HrConflictException) { /* ya postuló: respuesta uniforme */ }
            cand.id.takeIf { existing == null }
        }
        // El CV solo se adjunta a candidatos nuevos: un tercero no puede añadir archivos al expediente de otra persona.
        if (checked != null && candidateId != null) {
            runCatching { storeDocument(actor, candidateId, CandidateDocumentKind.CV, UploadedFile(checked.fileName, checked.contentType, checked.bytes)) }
        }
        return receipt
    }

    // ---------------- Reglas internas ----------------

    private suspend fun requireCompensation(p: HrPermission, write: Boolean = true): HrActor {
        val actor = access.require(p)
        val needed = if (write) HrPermission.COMPENSATION_WRITE else HrPermission.COMPENSATION_READ
        if (!actor.can(needed)) throw HrForbiddenException("Permiso requerido: $needed")
        return actor
    }

    private suspend fun transition(id: UUID, expectedVersion: Long, p: HrPermission, action: String, comment: String?,
                                   change: suspend (JobRequisition, HrActor) -> JobRequisition): JobRequisition {
        val actor = access.require(p)
        return uow.inTransaction {
            val r = loadRequisition(actor, id)
            val saved = repo.updateRequisition(change(r, actor).copy(updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, action, id, r.auditSnapshot(), saved.auditSnapshot() + ("comment" to comment), ENTITY_REQUISITION))
            saved
        }
    }

    private suspend fun offerTransition(actor: HrActor, id: UUID, expectedVersion: Long, action: String, change: suspend (JobOffer) -> JobOffer): JobOffer =
        uow.inTransaction {
            val o = repo.findOffer(actor.tenantId, id) ?: throw HrNotFoundException("Oferta $id no existe")
            loadActive(actor, o.applicationId)
            val saved = repo.updateOffer(change(o).copy(updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, action, o.applicationId, o.auditSnapshot(), saved.auditSnapshot(), ENTITY_APPLICATION))
            saved
        }

    private suspend fun close(applicationId: UUID, expectedVersion: Long, reason: String, status: ApplicationStatus): JobApplication {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val why = requireText(reason, "reason")
        return uow.inTransaction {
            val a = loadActive(actor, applicationId)
            val target = if (status == ApplicationStatus.DISCARDED) ensureStages(actor).first { it.kind == StageKind.DISCARDED }.id else a.stageId
            repo.offersByApplication(actor.tenantId, a.id).filter { it.status in OPEN_OFFERS }.forEach {
                repo.updateOffer(it.copy(status = OfferStatus.WITHDRAWN, comment = why, updatedAt = now()), it.version) ?: conflict()
            }
            val saved = repo.updateApplication(a.copy(status = status, stageId = target, closeReason = why, updatedAt = now()), expectedVersion) ?: conflict()
            record(actor, a, target, status.name, why)
            saved
        }
    }

    private suspend fun applyInternal(actor: HrActor, vacancyId: UUID, cand: Candidate, source: String?): JobApplication {
        val v = loadVacancy(actor, vacancyId)
        if (v.status != VacancyStatus.OPEN) throw HrConflictException("La vacante no está abierta")
        if (cand.anonymized) throw HrConflictException("El candidato fue anonimizado")
        if (repo.applicationsByCandidate(actor.tenantId, cand.id).any { it.vacancyId == vacancyId }) throw HrConflictException("El candidato ya postuló a esta vacante")
        val first = ensureStages(actor).first { it.kind == StageKind.APPLIED }
        val ts = now()
        val a = JobApplication(UUID.randomUUID(), actor.tenantId, vacancyId, cand.id, first.id, ApplicationStatus.ACTIVE, source ?: cand.source,
            null, null, 0, ts, ts)
        repo.insertApplication(a)
        repo.insertEvent(ApplicationEvent(UUID.randomUUID(), actor.tenantId, a.id, null, first.id, "APPLIED", null, actor.userId, ts))
        audit.record(event(actor, "APPLICATION_CREATED", a.id, null, mapOf("vacancyId" to vacancyId.toString(), "candidateId" to cand.id.toString(),
            "source" to a.source), ENTITY_APPLICATION))
        return a
    }

    private suspend fun insertCandidate(actor: HrActor, c: CandidateCommand, consentVersion: String, retention: Int): Candidate {
        c.idNumber?.let { n -> repo.candidateByIdNumber(actor.tenantId, n)?.let { throw HrConflictException("Ya existe un candidato con identificación $n (${it.id})") } }
        val ts = now()
        val cand = Candidate(UUID.randomUUID(), actor.tenantId, c.firstName, c.lastName, c.idType, c.idNumber, c.email, c.phone, c.source, c.summary,
            c.competencies, ts, consentVersion, today().plusDays(retention.toLong()), false, actor.userId, 0, ts, ts)
        repo.insertCandidate(cand)
        audit.record(event(actor, "CANDIDATE_REGISTERED", cand.id, null, mapOf("source" to c.source, "consentVersion" to consentVersion,
            "retentionUntil" to cand.retentionUntil.toString()), ENTITY_CANDIDATE))
        return cand
    }

    private suspend fun anonymizeInternal(actor: HrActor, c: Candidate, reason: String): Candidate {
        if (c.anonymized) return c
        if (repo.applicationsByCandidate(actor.tenantId, c.id).any { it.status == ApplicationStatus.ACTIVE })
            throw HrConflictException("El candidato tiene postulaciones activas")
        val docs = repo.candidateDocuments(actor.tenantId, c.id)
        val saved = uow.inTransaction {
            repo.deleteCandidateDocuments(actor.tenantId, c.id)
            val s = repo.updateCandidate(c.copy(firstName = "Anonimizado", lastName = "-", idType = null, idNumber = null, email = null, phone = null,
                summary = null, competencies = emptyList(), anonymized = true, updatedAt = now()), c.version) ?: conflict()
            audit.record(event(actor, "CANDIDATE_ANONYMIZED", c.id, null, mapOf("reason" to reason, "documents" to docs.size), ENTITY_CANDIDATE))
            s
        }
        // Tras confirmar el borrado lógico se eliminan los binarios; un fallo aquí deja objetos sin referencia, no datos accesibles.
        docs.forEach { runCatching { storage.delete(it.storageKey) } }
        return saved
    }

    private suspend fun record(actor: HrActor, a: JobApplication, to: UUID, action: String, comment: String?) {
        repo.insertEvent(ApplicationEvent(UUID.randomUUID(), actor.tenantId, a.id, a.stageId, to, action, comment, actor.userId, now()))
        audit.record(event(actor, "APPLICATION_$action", a.id, mapOf("stageId" to a.stageId.toString(), "status" to a.status.name),
            mapOf("stageId" to to.toString(), "comment" to comment), ENTITY_APPLICATION))
    }

    private suspend fun ensureStages(actor: HrActor): List<PipelineStage> {
        val existing = repo.stages(actor.tenantId)
        if (existing.isNotEmpty()) return existing.sortedBy { it.position }
        return uow.inTransaction {
            repo.stages(actor.tenantId).ifEmpty {
                DEFAULT_STAGES.mapIndexed { i, (kind, name) ->
                    PipelineStage(UUID.randomUUID(), actor.tenantId, kind.name, name, kind, (i + 1) * 10, true).also { repo.insertStage(it) }
                }
            }
        }.sortedBy { it.position }
    }

    private suspend fun loadRequisition(actor: HrActor, id: UUID) = repo.findRequisition(actor.tenantId, id) ?: throw HrNotFoundException("Solicitud $id no existe")
    private suspend fun loadVacancy(actor: HrActor, id: UUID) = repo.findVacancy(actor.tenantId, id) ?: throw HrNotFoundException("Vacante $id no existe")
    private suspend fun loadCandidate(actor: HrActor, id: UUID) = repo.findCandidate(actor.tenantId, id) ?: throw HrNotFoundException("Candidato $id no existe")
    private suspend fun loadApplication(actor: HrActor, id: UUID) = repo.findApplication(actor.tenantId, id) ?: throw HrNotFoundException("Postulación $id no existe")
    private suspend fun loadActive(actor: HrActor, id: UUID) = loadApplication(actor, id).also {
        if (it.status != ApplicationStatus.ACTIVE) throw HrConflictException("La postulación está cerrada (${it.status})")
    }

    private fun validateRequisition(c: RequisitionCommand): RequisitionCommand {
        if (c.openings !in 1..500) throw HrValidationException("openings debe estar entre 1 y 500")
        listOf(c.salaryMin, c.salaryMax).forEach { if (it <= BigDecimal.ZERO || it.scale() > 2) throw HrValidationException("Remuneración inválida") }
        if (c.salaryMax < c.salaryMin) throw HrValidationException("salaryMax debe ser ≥ salaryMin")
        return c.copy(justification = requireText(c.justification, "justification"), contractType = normalizeCode(c.contractType),
            competencies = validateRequired(c.competencies))
    }

    private fun validateRequired(list: List<RequiredCompetency>): List<RequiredCompetency> {
        if (list.size > 30) throw HrValidationException("Máximo 30 competencias")
        val out = list.map {
            if (it.minLevel !in 1..5) throw HrValidationException("minLevel debe estar entre 1 y 5")
            RequiredCompetency(requireName(it.name, "competencia").take(100), it.minLevel)
        }
        if (out.map { it.name.lowercase() }.toSet().size != out.size) throw HrValidationException("Competencia repetida")
        return out
    }

    private fun validateVacancy(c: VacancyCommand): VacancyCommand {
        if (c.openings !in 1..500) throw HrValidationException("openings debe estar entre 1 y 500")
        return c.copy(title = requireName(c.title, "title"), description = optionalText(c.description, "description", 10_000),
            requirements = optionalText(c.requirements, "requirements", 10_000))
    }

    private fun validateCandidate(c: CandidateCommand): CandidateCommand {
        val idNumber = when {
            c.idNumber.isNullOrBlank() -> null
            c.idType == null -> throw HrValidationException("idType es obligatorio con idNumber")
            else -> EcuadorIdValidator.normalize(c.idType, c.idNumber) ?: throw HrValidationException("Identificación inválida")
        }
        val email = optionalText(c.email, "email", 200)?.lowercase()?.also { if (!EMAIL.matches(it)) throw HrValidationException("email inválido") }
        val phone = optionalText(c.phone, "phone", 30)
        if (email == null && phone == null) throw HrValidationException("Registre email o teléfono")
        if (c.competencies.size > 50) throw HrValidationException("Máximo 50 competencias")
        val comps = c.competencies.map {
            if (it.level !in 1..5) throw HrValidationException("level debe estar entre 1 y 5")
            CandidateCompetency(requireName(it.name, "competencia").take(100), it.level)
        }.distinctBy { it.name.lowercase() }
        return c.copy(firstName = requireName(c.firstName, "firstName").take(100), lastName = requireName(c.lastName, "lastName").take(100),
            idType = if (idNumber == null) null else c.idType, idNumber = idNumber, email = email, phone = phone, source = normalizeCode(c.source),
            summary = optionalText(c.summary, "summary", 10_000), competencies = comps)
    }

    private fun validateConsent(c: ConsentCommand): Pair<String, Int> {
        if (!c.accepted) throw HrValidationException("Se requiere el consentimiento del titular para el tratamiento de sus datos")
        if (c.retentionDays !in 1..3650) throw HrValidationException("retentionDays debe estar entre 1 y 3650")
        val v = c.version.trim()
        if (v.isEmpty() || v.length > 30) throw HrValidationException("Versión del consentimiento inválida")
        return v to c.retentionDays
    }

    private fun requireText(raw: String?, field: String): String = optionalText(raw, field, 4000) ?: throw HrValidationException("$field es obligatorio")

    private fun vacancySnapshot(v: Vacancy) = mapOf("title" to v.title, "openings" to v.openings, "filled" to v.filled, "published" to v.published,
        "status" to v.status.name, "closesOn" to v.closesOn?.toString(), "version" to v.version)

    private fun conflict(): Nothing = throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")

    private fun today() = LocalDate.now(DEFAULT_ZONE)

    companion object {
        /** Actor técnico del portal público (sin permisos); queda en la auditoría de lo que hace una persona externa. */
        val PORTAL_USER: UUID = UUID(0, 1)
        const val PORTAL_SOURCE = "PORTAL"
        const val ENTITY_REQUISITION = "JOB_REQUISITION"
        const val ENTITY_VACANCY = "VACANCY"
        const val ENTITY_STAGE = "PIPELINE_STAGE"
        const val ENTITY_CANDIDATE = "CANDIDATE"
        const val ENTITY_APPLICATION = "JOB_APPLICATION"
        private val HUNDRED = BigDecimal(100).setScale(0, RoundingMode.UNNECESSARY)
        private val EMAIL = Regex("^[^@\\s]{1,64}@[^@\\s]{1,190}\\.[A-Za-z]{2,}$")
        private val OPEN_OFFERS = setOf(OfferStatus.PENDING_APPROVAL, OfferStatus.APPROVED, OfferStatus.ACCEPTED)
        val DEFAULT_STAGES = listOf(
            StageKind.APPLIED to "Postulación", StageKind.SCREENING to "Preselección", StageKind.ASSESSMENT to "Evaluación",
            StageKind.INTERVIEW to "Entrevista", StageKind.VALIDATION to "Validación", StageKind.OFFER to "Oferta",
            StageKind.HIRED to "Contratación", StageKind.DISCARDED to "Descartado",
        )
    }
}
