package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.*
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.service.hr.performance.PerformanceService
import java.util.UUID

/** Desempeño (RR. HH. §4.7): ciclos, KPI, metas, evaluaciones 180°/360°, calibración, planes de mejora y matriz de talento. */
@RestController
@RequestMapping("/api/v1/hr/performance")
class PerformanceController(private val service: PerformanceService) {

    @GetMapping("/cycles") suspend fun cycles() = service.cycles()

    @PostMapping("/cycles") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createCycle(@RequestBody r: CycleRequest) = service.createCycle(r.toCommand())

    @PutMapping("/cycles/{id}")
    suspend fun updateCycle(@PathVariable id: UUID, @RequestBody r: CycleRequest) =
        service.updateCycle(id, r.version ?: throw HrValidationException("version es obligatorio"), r.toCommand())

    @PostMapping("/cycles/{id}/open") suspend fun open(@PathVariable id: UUID, @RequestBody r: VersionRequest) = service.openCycle(id, r.version)
    @PostMapping("/cycles/{id}/close") suspend fun close(@PathVariable id: UUID, @RequestBody r: VersionRequest) = service.closeCycle(id, r.version)

    @GetMapping("/cycles/{id}/reviews") suspend fun reviews(@PathVariable id: UUID) = service.reviews(id)

    @PostMapping("/cycles/{id}/reviews") @ResponseStatus(HttpStatus.CREATED)
    suspend fun start(@PathVariable id: UUID, @RequestBody r: StartReviewsRequest) = service.startReviews(id, r.reviews)

    @GetMapping("/cycles/{id}/talent-matrix") suspend fun matrix(@PathVariable id: UUID) = service.talentMatrix(id)

    @GetMapping("/cycles/{cycleId}/org-units/{unitId}/goals")
    suspend fun unitGoals(@PathVariable cycleId: UUID, @PathVariable unitId: UUID) = service.unitGoals(cycleId, unitId)

    @GetMapping("/positions/{positionId}/kpis")
    suspend fun kpis(@PathVariable positionId: UUID, @RequestParam(defaultValue = "false") includeInactive: Boolean) = service.kpis(positionId, includeInactive)

    @PostMapping("/kpis") @ResponseStatus(HttpStatus.CREATED)
    suspend fun defineKpi(@RequestBody r: KpiRequest) = service.defineKpi(r.toCommand())

    @PatchMapping("/kpis/{id}/active") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun kpiActive(@PathVariable id: UUID, @RequestBody r: ActiveRequest) = service.setKpiActive(id, r.active)

    @PostMapping("/goals") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createGoal(@RequestBody r: GoalRequest) = service.createGoal(r.toCommand())

    @PostMapping("/goals/{id}/progress")
    suspend fun progress(@PathVariable id: UUID, @RequestBody r: GoalProgressRequest) = service.updateGoalProgress(id, r.version, r.progress, r.status)

    @GetMapping("/cycles/{cycleId}/employees/{employeeId}/goals")
    suspend fun goals(@PathVariable cycleId: UUID, @PathVariable employeeId: UUID) = service.goals(cycleId, employeeId)

    @GetMapping("/me/pending") suspend fun pending() = service.myPending()
    @GetMapping("/me/reviews") suspend fun myReviews() = service.myReviews()

    @PostMapping("/responses/{id}/submit")
    suspend fun submit(@PathVariable id: UUID, @RequestBody r: SubmitRequest) = service.submit(id, r.ratings, r.comments)

    @GetMapping("/reviews/{id}") suspend fun review(@PathVariable id: UUID) = service.review(id)

    @PostMapping("/reviews/{id}/calibrate")
    suspend fun calibrate(@PathVariable id: UUID, @RequestBody r: CalibrationRequest) = service.calibrate(id, r.version, r.toCommand())

    @PostMapping("/reviews/{id}/acknowledge")
    suspend fun acknowledge(@PathVariable id: UUID, @RequestBody r: AcknowledgeRequest) = service.acknowledge(id, r.version, r.comment)

    @PostMapping("/plans") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createPlan(@RequestBody r: PlanRequest) = service.createPlan(r.toCommand())

    @GetMapping("/employees/{employeeId}/plans") suspend fun plans(@PathVariable employeeId: UUID) = service.plans(employeeId)

    @PostMapping("/plans/{planId}/actions/{actionId}/done")
    suspend fun done(@PathVariable planId: UUID, @PathVariable actionId: UUID, @RequestBody r: ActionDoneRequest) = service.completeAction(planId, actionId, r.note)

    @PostMapping("/plans/{planId}/close")
    suspend fun closePlan(@PathVariable planId: UUID, @RequestBody r: PlanCloseRequest) = service.closePlan(planId, r.version, r.status, r.outcome)
}
