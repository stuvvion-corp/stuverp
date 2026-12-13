package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.*
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.relations.*
import org.stuvvion.stuverp.core.service.hr.relations.EngagementService
import org.stuvvion.stuverp.core.service.hr.relations.InstitutionalService
import org.stuvvion.stuverp.core.service.hr.relations.LaborRelationsService
import java.time.Instant
import java.util.UUID

/** Gestión institucional y relaciones laborales (RR. HH. §4.8). */
@RestController
@RequestMapping("/api/v1/hr/relations")
class RelationsController(
    private val institutional: InstitutionalService,
    private val labor: LaborRelationsService,
    private val engagement: EngagementService,
) {
    private fun v(version: Long?) = version ?: throw HrValidationException("version es obligatorio")

    // Publicaciones
    @GetMapping("/publications") suspend fun publications(@RequestParam(required = false) type: PublicationType?, @RequestParam(required = false) status: PublicationStatus?) =
        institutional.publications(type, status)
    @PostMapping("/publications") @ResponseStatus(HttpStatus.CREATED) suspend fun draft(@RequestBody r: PublicationRequest) = institutional.createPublication(r.toCommand())
    @GetMapping("/publications/{id}") suspend fun publication(@PathVariable id: UUID) = institutional.publication(id)
    @PutMapping("/publications/{id}") suspend fun updateDraft(@PathVariable id: UUID, @RequestBody r: PublicationRequest) = institutional.updateDraft(id, v(r.version), r.toCommand())
    @PostMapping("/publications/{id}/publish") suspend fun publish(@PathVariable id: UUID, @RequestBody r: VersionRequest) = institutional.publish(id, r.version)
    @PostMapping("/publications/{id}/archive") suspend fun archive(@PathVariable id: UUID, @RequestBody r: VersionRequest) = institutional.archive(id, r.version)
    @PostMapping("/publications/{id}/acknowledge") suspend fun ack(@PathVariable id: UUID) = institutional.acknowledge(id)
    @GetMapping("/publications/{id}/acknowledgements") suspend fun ackReport(@PathVariable id: UUID) = institutional.ackReport(id)
    @GetMapping("/publications/search") suspend fun search(@RequestParam q: String, @RequestParam(defaultValue = "10") limit: Int) = institutional.search(q, limit)
    @GetMapping("/me/inbox") suspend fun inbox() = institutional.inbox()

    // Comités y actas
    @GetMapping("/committees") suspend fun committees(@RequestParam(defaultValue = "false") includeInactive: Boolean) = institutional.committees(includeInactive)
    @PostMapping("/committees") @ResponseStatus(HttpStatus.CREATED) suspend fun committee(@RequestBody r: CommitteeRequest) = institutional.createCommittee(r.toCommand())
    @PutMapping("/committees/{id}") suspend fun updateCommittee(@PathVariable id: UUID, @RequestBody r: CommitteeRequest) = institutional.updateCommittee(id, v(r.version), r.toCommand(), r.active)
    @GetMapping("/minutes") suspend fun minutes(@RequestParam(required = false) committeeId: UUID?) = institutional.minutes(committeeId)
    @PostMapping("/minutes") @ResponseStatus(HttpStatus.CREATED) suspend fun draftMinutes(@RequestBody r: MinutesRequest) = institutional.draftMinutes(r.toCommand())
    @PutMapping("/minutes/{id}") suspend fun updateMinutes(@PathVariable id: UUID, @RequestBody r: MinutesRequest) = institutional.updateMinutes(id, v(r.version), r.toCommand())
    @PostMapping("/minutes/{id}/approve") suspend fun approveMinutes(@PathVariable id: UUID, @RequestBody r: VersionRequest) = institutional.approveMinutes(id, r.version)

    // Solicitudes institucionales
    @GetMapping("/request-types") suspend fun requestTypes(@RequestParam(defaultValue = "false") includeInactive: Boolean) = institutional.requestTypes(includeInactive)
    @PostMapping("/request-types") @ResponseStatus(HttpStatus.CREATED) suspend fun requestType(@RequestBody r: RequestTypeRequest) = institutional.createRequestType(r.toCommand())
    @PutMapping("/request-types/{id}") suspend fun updateRequestType(@PathVariable id: UUID, @RequestBody r: RequestTypeRequest) =
        institutional.updateRequestType(id, v(r.version), r.toCommand(), r.active)
    @PostMapping("/requests") @ResponseStatus(HttpStatus.CREATED) suspend fun submit(@RequestBody r: InstitutionalRequestBody) = institutional.submitRequest(r.typeId, r.subject, r.detail)
    @GetMapping("/me/requests") suspend fun myRequests() = institutional.myRequests()
    @GetMapping("/requests/pending") suspend fun pendingRequests() = institutional.pendingForMe()
    @PostMapping("/requests/{id}/decision") suspend fun decide(@PathVariable id: UUID, @RequestBody r: DecisionRequest) = institutional.decideRequest(id, r.version, r.approve, r.comment)
    @PostMapping("/requests/{id}/cancel") suspend fun cancelRequest(@PathVariable id: UUID, @RequestBody r: VersionRequest) = institutional.cancelRequest(id, r.version)

    // Denuncias e investigaciones
    @PostMapping("/reports") @ResponseStatus(HttpStatus.CREATED) suspend fun report(@RequestBody r: ReportRequest) = labor.report(r.toCommand())
    @PostMapping("/reports/follow-up") suspend fun followUp(@RequestBody r: TrackingRequest) = labor.followUp(r.trackingCode, r.accessKey)
    @PostMapping("/reports/message") @ResponseStatus(HttpStatus.CREATED)
    suspend fun reporterMessage(@RequestBody r: TrackingRequest) = labor.reporterMessage(r.trackingCode, r.accessKey, r.text ?: throw HrValidationException("text es obligatorio"))
    @GetMapping("/cases") suspend fun cases(@RequestParam(required = false) status: CaseStatus?) = labor.cases(status)
    @GetMapping("/cases/assigned") suspend fun assigned() = labor.assignedToMe()
    @GetMapping("/cases/{id}") suspend fun case(@PathVariable id: UUID) = labor.caseDetail(id)
    @PostMapping("/cases/{id}/investigators") suspend fun investigators(@PathVariable id: UUID, @RequestBody r: InvestigatorsRequest) = labor.assignInvestigators(id, r.version, r.userIds)
    @PostMapping("/cases/{id}/entries") @ResponseStatus(HttpStatus.CREATED) suspend fun entry(@PathVariable id: UUID, @RequestBody r: CaseEntryRequest) = labor.addEntry(id, r.kind, r.text)
    @PostMapping("/cases/{id}/resolve") suspend fun resolveCase(@PathVariable id: UUID, @RequestBody r: CaseResolutionRequest) =
        labor.resolveCase(id, r.version, r.status, r.resolution, r.messageToReporter)

    // Procesos disciplinarios
    @GetMapping("/disciplinary") suspend fun disciplinary(@RequestParam(required = false) employeeId: UUID?, @RequestParam(required = false) status: DisciplinaryStatus?) =
        labor.disciplinaryList(employeeId, status)
    @PostMapping("/disciplinary") @ResponseStatus(HttpStatus.CREATED) suspend fun open(@RequestBody r: DisciplinaryRequest) = labor.openDisciplinary(r.toCommand())
    @GetMapping("/disciplinary/{id}") suspend fun disciplinaryDetail(@PathVariable id: UUID) = labor.disciplinaryDetail(id)
    @GetMapping("/me/disciplinary") suspend fun myDisciplinary() = labor.myDisciplinary()
    @PostMapping("/disciplinary/{id}/notify") suspend fun notify(@PathVariable id: UUID, @RequestBody r: NotifyRequest) = labor.notify(id, r.version, r.defenseDays)
    @PostMapping("/disciplinary/{id}/defense") suspend fun defense(@PathVariable id: UUID, @RequestBody r: TextVersionRequest) = labor.submitDefense(id, r.version, r.text)
    @PostMapping("/disciplinary/{id}/resolve") suspend fun resolve(@PathVariable id: UUID, @RequestBody r: DisciplinaryResolutionRequest) =
        labor.resolveDisciplinary(id, r.version, r.sanction, r.reason, r.appealDays)
    @PostMapping("/disciplinary/{id}/appeal") suspend fun appeal(@PathVariable id: UUID, @RequestBody r: TextVersionRequest) = labor.appeal(id, r.version, r.text)
    @PostMapping("/disciplinary/{id}/appeal-decision") suspend fun appealDecision(@PathVariable id: UUID, @RequestBody r: AppealDecisionRequest) =
        labor.decideAppeal(id, r.version, r.upheld, r.decision)
    @PostMapping("/disciplinary/{id}/close") suspend fun closeDisciplinary(@PathVariable id: UUID, @RequestBody r: VersionRequest) = labor.closeDisciplinary(id, r.version)
    @PostMapping("/disciplinary/{id}/cancel") suspend fun cancelDisciplinary(@PathVariable id: UUID, @RequestBody r: ReasonVersionRequest) = labor.cancelDisciplinary(id, r.version, r.reason)

    // Clima, reconocimientos y eventos
    @GetMapping("/surveys") suspend fun surveys(@RequestParam(required = false) status: SurveyStatus?) = engagement.surveys(status)
    @PostMapping("/surveys") @ResponseStatus(HttpStatus.CREATED) suspend fun survey(@RequestBody r: SurveyRequest) = engagement.createSurvey(r.toCommand())
    @PostMapping("/surveys/{id}/open") suspend fun openSurvey(@PathVariable id: UUID, @RequestBody r: VersionRequest) = engagement.openSurvey(id, r.version)
    @PostMapping("/surveys/{id}/close") suspend fun closeSurvey(@PathVariable id: UUID, @RequestBody r: VersionRequest) = engagement.closeSurvey(id, r.version)
    @GetMapping("/surveys/{id}/results") suspend fun results(@PathVariable id: UUID) = engagement.results(id)
    @GetMapping("/me/surveys") suspend fun mySurveys() = engagement.myOpenSurveys()
    @PostMapping("/surveys/{id}/answers") @ResponseStatus(HttpStatus.NO_CONTENT) suspend fun answer(@PathVariable id: UUID, @RequestBody r: SurveyAnswerRequest) = engagement.answer(id, r.answers)

    @PostMapping("/recognitions") @ResponseStatus(HttpStatus.CREATED) suspend fun recognize(@RequestBody r: RecognitionRequest) =
        engagement.recognize(r.toEmployeeId, r.category, r.message, r.isPublic)
    @GetMapping("/recognitions/wall") suspend fun wall(@RequestParam(defaultValue = "50") limit: Int) = engagement.recognitionWall(limit)
    @GetMapping("/me/recognitions") suspend fun myRecognitions() = engagement.recognitionsOf(null)
    @GetMapping("/employees/{id}/recognitions") suspend fun recognitions(@PathVariable id: UUID) = engagement.recognitionsOf(id)

    @GetMapping("/events") suspend fun events(@RequestParam from: Instant, @RequestParam to: Instant) = engagement.events(from, to)
    @PostMapping("/events") @ResponseStatus(HttpStatus.CREATED) suspend fun event(@RequestBody r: EventRequest) = engagement.createEvent(r.toCommand())
    @PostMapping("/events/{id}/status") suspend fun eventStatus(@PathVariable id: UUID, @RequestBody r: EventStatusRequest) = engagement.setEventStatus(id, r.version, r.status)
    @PostMapping("/events/{id}/registration") @ResponseStatus(HttpStatus.NO_CONTENT) suspend fun register(@PathVariable id: UUID) = engagement.register(id)
    @DeleteMapping("/events/{id}/registration") @ResponseStatus(HttpStatus.NO_CONTENT) suspend fun unregister(@PathVariable id: UUID) = engagement.unregister(id)
    @GetMapping("/events/{id}/registrations") suspend fun registrations(@PathVariable id: UUID) = engagement.registrations(id)
}
