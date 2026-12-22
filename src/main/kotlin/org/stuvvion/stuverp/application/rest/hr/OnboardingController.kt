package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.*
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingStatus
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService.Companion.DEFAULT_ZONE
import org.stuvvion.stuverp.core.service.hr.onboarding.OnboardingService
import java.time.LocalDate
import java.util.UUID

/** Onboarding institucional (RR. HH. §4.2). */
@RestController
@RequestMapping("/api/v1/hr/onboarding")
class OnboardingController(private val service: OnboardingService) {
    private fun today() = LocalDate.now(DEFAULT_ZONE)

    @GetMapping("/templates") suspend fun templates(@RequestParam(defaultValue = "false") includeInactive: Boolean) = service.templates(includeInactive)
    @PostMapping("/templates") @ResponseStatus(HttpStatus.CREATED) suspend fun createTemplate(@RequestBody r: OnboardingTemplateRequest) = service.createTemplate(r.toCommand())
    @PutMapping("/templates/{id}")
    suspend fun updateTemplate(@PathVariable id: UUID, @RequestBody r: OnboardingTemplateRequest) =
        service.updateTemplate(id, r.version ?: throw HrValidationException("version es obligatorio"), r.toCommand(), r.active)

    @PostMapping("/employees/{employeeId}/start") @ResponseStatus(HttpStatus.CREATED)
    suspend fun start(@PathVariable employeeId: UUID, @RequestBody(required = false) r: StartOnboardingRequest?) =
        OnboardingViewResponse.of(service.start(employeeId, r?.templateId, r?.startDate), today())
    @GetMapping("/employees/{employeeId}") suspend fun forEmployee(@PathVariable employeeId: UUID) = service.forEmployee(employeeId)?.let { OnboardingViewResponse.of(it, today()) }
    @GetMapping("/me") suspend fun mine() = service.mine()?.let { OnboardingViewResponse.of(it, today()) }

    @GetMapping("/plans") suspend fun plans(@RequestParam(required = false) status: OnboardingStatus?) = service.plans(status)
    @GetMapping("/overdue") suspend fun overdue() = service.overdue()
    @PostMapping("/plans/{planId}/tasks/{taskId}/complete")
    suspend fun complete(@PathVariable planId: UUID, @PathVariable taskId: UUID, @RequestBody r: CompleteOnboardingTaskRequest) =
        OnboardingViewResponse.of(service.completeTask(planId, taskId, r.version, r.notes), today())
    @PostMapping("/plans/{planId}/cancel") suspend fun cancel(@PathVariable planId: UUID, @RequestBody r: ReasonVersionRequest) = service.cancel(planId, r.version, r.reason)
}
