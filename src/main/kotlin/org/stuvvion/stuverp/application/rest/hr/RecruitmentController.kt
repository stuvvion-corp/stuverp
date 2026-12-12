package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.codec.multipart.FilePart
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.*
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.recruitment.CandidateDocumentKind
import org.stuvvion.stuverp.core.model.hr.recruitment.RequisitionStatus
import org.stuvvion.stuverp.core.model.hr.recruitment.VacancyStatus
import org.stuvvion.stuverp.core.service.hr.recruitment.ImportRow
import org.stuvvion.stuverp.core.service.hr.recruitment.RecruitmentService
import java.nio.charset.StandardCharsets
import java.util.UUID

/** ATS (RR. HH. §4.2): solicitudes, vacantes, pipeline, candidatos, postulaciones, evaluaciones, ofertas y contratación. */
@RestController
@RequestMapping("/api/v1/hr/recruitment")
class RecruitmentController(private val service: RecruitmentService) {

    // Solicitudes de vacante
    @GetMapping("/requisitions")
    suspend fun requisitions(@RequestParam(required = false) status: RequisitionStatus?) = service.requisitions(status)

    @GetMapping("/requisitions/{id}")
    suspend fun requisition(@PathVariable id: UUID) = service.requisition(id)

    @PostMapping("/requisitions") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createRequisition(@RequestBody r: RequisitionRequest) = service.createRequisition(r.toCommand())

    @PutMapping("/requisitions/{id}")
    suspend fun updateRequisition(@PathVariable id: UUID, @RequestBody r: RequisitionRequest) =
        service.updateRequisition(id, r.version ?: throw HrValidationException("version es obligatorio"), r.toCommand())

    @PostMapping("/requisitions/{id}/submit")
    suspend fun submit(@PathVariable id: UUID, @RequestBody r: VersionRequest) = service.submitRequisition(id, r.version)

    @PostMapping("/requisitions/{id}/approve")
    suspend fun approve(@PathVariable id: UUID, @RequestBody r: ApprovalRequest) = service.approveRequisition(id, r.version, r.step, r.comment)

    @PostMapping("/requisitions/{id}/reject")
    suspend fun reject(@PathVariable id: UUID, @RequestBody r: VersionedComment) = service.rejectRequisition(id, r.version, r.comment ?: "")

    @PostMapping("/requisitions/{id}/cancel")
    suspend fun cancel(@PathVariable id: UUID, @RequestBody r: VersionedComment) = service.cancelRequisition(id, r.version, r.comment ?: "")

    // Vacantes
    @GetMapping("/vacancies")
    suspend fun vacancies(@RequestParam(required = false) status: VacancyStatus?) = service.vacancies(status)

    @GetMapping("/vacancies/{id}")
    suspend fun vacancy(@PathVariable id: UUID) = service.vacancy(id)

    @PostMapping("/requisitions/{id}/vacancies") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createVacancy(@PathVariable id: UUID, @RequestBody r: VacancyRequest) = service.createVacancy(id, r.toCommand())

    @PutMapping("/vacancies/{id}")
    suspend fun updateVacancy(@PathVariable id: UUID, @RequestBody r: VacancyRequest) =
        service.updateVacancy(id, r.version ?: throw HrValidationException("version es obligatorio"), r.toCommand(), r.status)

    @GetMapping("/vacancies/{id}/applications")
    suspend fun applications(@PathVariable id: UUID) = service.applications(id)

    @PostMapping("/vacancies/{id}/applications") @ResponseStatus(HttpStatus.CREATED)
    suspend fun apply(@PathVariable id: UUID, @RequestBody r: ApplyRequest) = service.apply(id, r.candidateId, r.source)

    @PostMapping("/vacancies/{id}/applications/import")
    suspend fun import(@PathVariable id: UUID, @RequestBody r: ImportRequest) =
        service.importApplications(id, r.rows.map { ImportRow(it.candidate.toCommand(), it.consent.toCommand()) })

    // Pipeline
    @GetMapping("/stages")
    suspend fun stages() = service.stages()

    @PostMapping("/stages") @ResponseStatus(HttpStatus.CREATED)
    suspend fun addStage(@RequestBody r: StageRequest) = service.addStage(r.code ?: throw HrValidationException("code es obligatorio"), r.name, r.position)

    @PutMapping("/stages/{id}")
    suspend fun updateStage(@PathVariable id: UUID, @RequestBody r: StageRequest) = service.updateStage(id, r.name, r.position, r.active)

    // Candidatos
    @GetMapping("/candidates")
    suspend fun candidates(@RequestParam(required = false) search: String?, @RequestParam(defaultValue = "50") limit: Int,
                           @RequestParam(defaultValue = "0") offset: Int) = service.searchCandidates(search, limit, offset)

    @PostMapping("/candidates") @ResponseStatus(HttpStatus.CREATED)
    suspend fun register(@RequestBody r: RegisterCandidateRequest) = service.registerCandidate(r.candidate.toCommand(), r.consent.toCommand())

    @GetMapping("/candidates/{id}")
    suspend fun candidate(@PathVariable id: UUID) = service.candidate(id)

    @PutMapping("/candidates/{id}")
    suspend fun updateCandidate(@PathVariable id: UUID, @RequestBody r: UpdateCandidateRequest) = service.updateCandidate(id, r.version, r.candidate.toCommand())

    @GetMapping("/candidates/{id}/applications")
    suspend fun candidateApplications(@PathVariable id: UUID) = service.candidateApplications(id)

    @PostMapping("/candidates/{id}/anonymize")
    suspend fun anonymize(@PathVariable id: UUID, @RequestBody r: ReasonRequest) = service.anonymize(id, r.reason)

    @PostMapping("/candidates/purge-expired")
    suspend fun purge() = mapOf("anonymized" to service.purgeExpired())

    @GetMapping("/candidates/{id}/documents")
    suspend fun documents(@PathVariable id: UUID) = service.documents(id).map { it.view() }

    @PostMapping("/candidates/{id}/documents", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE]) @ResponseStatus(HttpStatus.CREATED)
    suspend fun upload(@PathVariable id: UUID, @RequestParam kind: CandidateDocumentKind, @RequestPart("file") file: FilePart) =
        service.uploadDocument(id, kind, readUpload(file)).view()

    @GetMapping("/candidates/{id}/documents/{documentId}/content")
    suspend fun download(@PathVariable id: UUID, @PathVariable documentId: UUID): ResponseEntity<ByteArray> {
        val f = service.download(id, documentId)
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.fileName, StandardCharsets.UTF_8).build().toString())
            .header("X-Content-Type-Options", "nosniff").header(HttpHeaders.CACHE_CONTROL, "no-store").header("X-Checksum-SHA256", f.sha256)
            .body(f.bytes)
    }

    // Postulaciones
    @GetMapping("/applications/{id}")
    suspend fun application(@PathVariable id: UUID) = service.application(id)

    @PostMapping("/applications/{id}/stage")
    suspend fun move(@PathVariable id: UUID, @RequestBody r: MoveStageRequest) = service.moveStage(id, r.version, r.stageId, r.comment)

    @PostMapping("/applications/{id}/discard")
    suspend fun discard(@PathVariable id: UUID, @RequestBody r: CloseApplicationRequest) = service.discard(id, r.version, r.reason)

    @PostMapping("/applications/{id}/withdraw")
    suspend fun withdraw(@PathVariable id: UUID, @RequestBody r: CloseApplicationRequest) = service.withdraw(id, r.version, r.reason)

    @PostMapping("/applications/{id}/evaluations") @ResponseStatus(HttpStatus.CREATED)
    suspend fun evaluate(@PathVariable id: UUID, @RequestBody r: EvaluationRequest) = service.evaluate(id, r.toCommand())

    @PostMapping("/applications/{id}/offers") @ResponseStatus(HttpStatus.CREATED)
    suspend fun offer(@PathVariable id: UUID, @RequestBody r: OfferRequest) = service.createOffer(id, r.toCommand())

    @PostMapping("/applications/{id}/hire")
    suspend fun hire(@PathVariable id: UUID, @RequestBody r: VersionRequest) = service.hire(id, r.version)

    // Ofertas
    @PostMapping("/offers/{id}/decision")
    suspend fun decide(@PathVariable id: UUID, @RequestBody r: OfferDecisionRequest) = service.decideOffer(id, r.version, r.approve, r.comment)

    @PostMapping("/offers/{id}/response")
    suspend fun respond(@PathVariable id: UUID, @RequestBody r: OfferResponseRequest) = service.respondOffer(id, r.version, r.accepted, r.comment)

    @PostMapping("/offers/{id}/withdraw")
    suspend fun withdrawOffer(@PathVariable id: UUID, @RequestBody r: VersionedComment) = service.withdrawOffer(id, r.version, r.comment ?: "")
}

/** Vista pública del documento del candidato: sin la clave interna de almacenamiento. */
data class CandidateDocumentView(
    val id: UUID, val candidateId: UUID, val kind: CandidateDocumentKind, val fileName: String, val contentType: String,
    val sizeBytes: Long, val sha256: String, val uploadedBy: UUID, val uploadedAt: java.time.Instant,
)

fun org.stuvvion.stuverp.core.model.hr.recruitment.CandidateDocument.view() =
    CandidateDocumentView(id, candidateId, kind, fileName, contentType, sizeBytes, sha256, uploadedBy, uploadedAt)
