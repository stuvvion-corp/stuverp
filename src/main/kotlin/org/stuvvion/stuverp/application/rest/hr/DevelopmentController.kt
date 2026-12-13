package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.*
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.development.SessionStatus
import org.stuvvion.stuverp.core.model.hr.development.SuccessionStatus
import org.stuvvion.stuverp.core.service.hr.development.DevelopmentService
import org.stuvvion.stuverp.core.service.hr.development.SuccessionService
import java.util.UUID

/** Desarrollo (RR. HH. §4.7): capacitación, requisitos por cargo, brechas, rutas/planes de carrera y sucesión. */
@RestController
@RequestMapping("/api/v1/hr/development")
class DevelopmentController(private val service: DevelopmentService, private val succession: SuccessionService) {

    @GetMapping("/positions/{id}/requirements") suspend fun requirements(@PathVariable id: UUID) = service.requirements(id)
    @PutMapping("/positions/{id}/requirements") suspend fun setRequirements(@PathVariable id: UUID, @RequestBody r: RequirementsRequest) = service.setRequirements(id, r.requirements)

    @GetMapping("/courses") suspend fun courses(@RequestParam(defaultValue = "false") includeInactive: Boolean) = service.courses(includeInactive)
    @PostMapping("/courses") @ResponseStatus(HttpStatus.CREATED) suspend fun createCourse(@RequestBody r: CourseRequest) = service.createCourse(r.toCommand())
    @PutMapping("/courses/{id}")
    suspend fun updateCourse(@PathVariable id: UUID, @RequestBody r: CourseRequest) =
        service.updateCourse(id, r.version ?: throw HrValidationException("version es obligatorio"), r.toCommand(), r.active)

    @GetMapping("/sessions") suspend fun sessions(@RequestParam(required = false) courseId: UUID?, @RequestParam(required = false) status: SessionStatus?) = service.sessions(courseId, status)
    @PostMapping("/sessions") @ResponseStatus(HttpStatus.CREATED) suspend fun schedule(@RequestBody r: SessionRequest) = service.scheduleSession(r.toCommand())
    @GetMapping("/sessions/{id}/enrollments") suspend fun enrollments(@PathVariable id: UUID) = service.sessionEnrollments(id)
    @PostMapping("/sessions/{id}/enrollments") @ResponseStatus(HttpStatus.CREATED)
    suspend fun enroll(@PathVariable id: UUID, @RequestBody r: EnrollRequest) = service.enroll(id, r.employeeId, r.reason)
    @PostMapping("/sessions/{id}/complete") suspend fun complete(@PathVariable id: UUID, @RequestBody r: VersionRequest) = service.completeSession(id, r.version)
    @PostMapping("/sessions/{id}/cancel") suspend fun cancel(@PathVariable id: UUID, @RequestBody r: ReasonVersionRequest) = service.cancelSession(id, r.version, r.reason)

    @GetMapping("/enrollments/pending") suspend fun pending() = service.pendingApprovals()
    @PostMapping("/enrollments/{id}/decision")
    suspend fun decide(@PathVariable id: UUID, @RequestBody r: EnrollmentDecisionRequest) = service.decide(id, r.version, r.approve, r.comment)
    @PostMapping("/enrollments/{id}/withdraw") suspend fun withdraw(@PathVariable id: UUID, @RequestBody r: WithdrawRequest) = service.withdraw(id, r.version, r.reason)
    @PostMapping("/enrollments/{id}/result")
    suspend fun result(@PathVariable id: UUID, @RequestBody r: TrainingResultRequest) = service.recordResult(id, r.version, r.attendancePct, r.score)

    @GetMapping("/me/training") suspend fun myTraining() = service.history(null)
    @GetMapping("/employees/{id}/training") suspend fun training(@PathVariable id: UUID) = service.history(id)
    @GetMapping("/training-hours") suspend fun hours(@RequestParam year: Int) = service.trainingHours(year)

    @GetMapping("/me/gaps") suspend fun myGaps(@RequestParam(required = false) targetPositionId: UUID?) = service.gapReport(null, targetPositionId)
    @GetMapping("/employees/{id}/gaps") suspend fun gaps(@PathVariable id: UUID, @RequestParam(required = false) targetPositionId: UUID?) = service.gapReport(id, targetPositionId)
    @GetMapping("/gaps/summary") suspend fun gapSummary(@RequestParam(required = false) orgUnitId: UUID?) = service.gapSummary(orgUnitId)

    @GetMapping("/career-paths") suspend fun paths(@RequestParam(defaultValue = "false") includeInactive: Boolean) = service.paths(includeInactive)
    @PostMapping("/career-paths") @ResponseStatus(HttpStatus.CREATED) suspend fun createPath(@RequestBody r: CareerPathRequest) = service.createPath(r.toCommand())
    @PutMapping("/career-paths/{id}")
    suspend fun updatePath(@PathVariable id: UUID, @RequestBody r: CareerPathRequest) =
        service.updatePath(id, r.version ?: throw HrValidationException("version es obligatorio"), r.toCommand(), r.active)

    @PostMapping("/career-plans") @ResponseStatus(HttpStatus.CREATED) suspend fun createPlan(@RequestBody r: CareerPlanRequest) = service.createCareerPlan(r.toCommand())
    @PostMapping("/career-plans/{id}/close")
    suspend fun closePlan(@PathVariable id: UUID, @RequestBody r: CareerPlanCloseRequest) = service.closeCareerPlan(id, r.version, r.status, r.outcome)
    @GetMapping("/me/career-plans") suspend fun myPlans() = service.careerPlans(null)
    @GetMapping("/employees/{id}/career-plans") suspend fun plans(@PathVariable id: UUID) = service.careerPlans(id)

    @GetMapping("/succession") suspend fun successionList(@RequestParam(required = false) status: SuccessionStatus?) = succession.list(status)
    @GetMapping("/succession/bench-strength") suspend fun bench() = succession.benchStrength()
    @PostMapping("/succession") @ResponseStatus(HttpStatus.CREATED) suspend fun createSuccession(@RequestBody r: SuccessionRequest) = succession.create(r.toCommand())
    @GetMapping("/succession/{id}") suspend fun successionDetail(@PathVariable id: UUID) = succession.detail(id)
    @PutMapping("/succession/{id}")
    suspend fun updateSuccession(@PathVariable id: UUID, @RequestBody r: SuccessionUpdateRequest) = succession.update(id, r.version, r.criticality, r.vacancyRisk, r.notes, r.status)
    @PostMapping("/succession/{id}/candidates") @ResponseStatus(HttpStatus.CREATED)
    suspend fun nominate(@PathVariable id: UUID, @RequestBody r: NominationRequest) = succession.nominate(id, r.employeeId, r.readiness, r.justification)
    @PostMapping("/succession/{id}/candidates/{candidateId}/remove") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun remove(@PathVariable id: UUID, @PathVariable candidateId: UUID, @RequestBody r: RemovalRequest) = succession.removeCandidate(id, candidateId, r.reason)
}
