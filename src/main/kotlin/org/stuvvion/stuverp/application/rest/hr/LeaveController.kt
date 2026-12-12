package org.stuvvion.stuverp.application.rest.hr

import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.*
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.service.hr.leave.LeaveService
import java.time.LocalDate
import java.util.UUID

/** Permisos, licencias y vacaciones: configuración, saldos, solicitudes y aprobaciones. */
@RestController
@RequestMapping("/api/v1/hr/leave")
class LeaveController(private val service: LeaveService) {

    @GetMapping("/types")
    suspend fun types(@RequestParam(defaultValue = "false") includeInactive: Boolean) = service.listTypes(includeInactive)

    @PostMapping("/types") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createType(@RequestBody req: LeaveTypeRequest) = service.createType(req.toCommand())

    @PutMapping("/types/{id}")
    suspend fun updateType(@PathVariable id: UUID, @RequestBody req: LeaveTypeRequest) =
        service.updateType(id, req.version ?: throw HrValidationException("version es obligatorio"), req.toCommand(), req.active)

    @GetMapping("/policies")
    suspend fun policies() = service.policies()

    @PostMapping("/policies") @ResponseStatus(HttpStatus.CREATED)
    suspend fun addPolicy(@RequestBody req: VacationPolicyRequest) = service.addPolicy(req.toCommand())

    @GetMapping("/me/balance")
    suspend fun myBalance() = service.myBalance()

    @GetMapping("/me/requests")
    suspend fun myRequests(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?) = service.myRequests(from, to)

    @PostMapping("/me/requests") @ResponseStatus(HttpStatus.CREATED)
    suspend fun request(@RequestBody req: LeaveRequestBody) = service.request(req.toCommand())

    @GetMapping("/employees/{id}/balance")
    suspend fun balance(@PathVariable id: UUID, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) asOf: LocalDate?) =
        service.balance(id, asOf)

    @GetMapping("/employees/{id}/adjustments")
    suspend fun adjustments(@PathVariable id: UUID) = service.adjustments(id)

    @PostMapping("/employees/{id}/adjustments") @ResponseStatus(HttpStatus.CREATED)
    suspend fun addAdjustment(@PathVariable id: UUID, @RequestBody req: LeaveAdjustmentRequest) = service.addAdjustment(id, req.days, req.reason)

    @GetMapping("/employees/{id}/requests")
    suspend fun employeeRequests(@PathVariable id: UUID,
                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?) =
        service.employeeRequests(id, from, to)

    @PostMapping("/employees/{id}/requests") @ResponseStatus(HttpStatus.CREATED)
    suspend fun requestFor(@PathVariable id: UUID, @RequestBody req: LeaveRequestBody) = service.requestFor(id, req.toCommand())

    @GetMapping("/approvals")
    suspend fun approvals() = service.pendingApprovals()

    @PostMapping("/requests/{id}/approve")
    suspend fun approve(@PathVariable id: UUID, @RequestBody req: LeaveDecisionRequest) = service.approve(id, req.version, req.comment)

    @PostMapping("/requests/{id}/reject")
    suspend fun reject(@PathVariable id: UUID, @RequestBody req: LeaveDecisionRequest) = service.reject(id, req.version, req.comment.orEmpty())

    @PostMapping("/requests/{id}/cancel")
    suspend fun cancel(@PathVariable id: UUID, @RequestBody req: LeaveDecisionRequest) = service.cancel(id, req.version, req.comment)
}
