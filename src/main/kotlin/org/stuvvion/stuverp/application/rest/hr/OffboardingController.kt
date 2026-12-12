package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.*
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.offboarding.SeparationStatus
import org.stuvvion.stuverp.core.service.hr.offboarding.OffboardingService
import java.util.UUID

/** Desvinculación: tipos de salida, procesos, checklist, liquidación, cierre y rotación. */
@RestController
@RequestMapping("/api/v1/hr/offboarding")
class OffboardingController(private val service: OffboardingService) {

    @GetMapping("/types")
    suspend fun types(@RequestParam(defaultValue = "false") includeInactive: Boolean) = service.listTypes(includeInactive)

    @PostMapping("/types") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createType(@RequestBody req: SeparationTypeRequest) = service.createType(req.toCommand())

    @PutMapping("/types/{id}")
    suspend fun updateType(@PathVariable id: UUID, @RequestBody req: SeparationTypeRequest) =
        service.updateType(id, req.version ?: throw HrValidationException("version es obligatorio"), req.toCommand(), req.active)

    @GetMapping("/separations")
    suspend fun list(@RequestParam(required = false) status: SeparationStatus?) = service.list(status)

    @PostMapping("/separations") @ResponseStatus(HttpStatus.CREATED)
    suspend fun request(@RequestBody req: SeparationRequest) = service.requestFor(req.employeeId, req.typeId, req.noticeDate, req.lastWorkingDay, req.reason)

    @GetMapping("/separations/{id}")
    suspend fun get(@PathVariable id: UUID) = service.get(id)

    @GetMapping("/employees/{id}/separations")
    suspend fun byEmployee(@PathVariable id: UUID) = service.byEmployee(id)

    @GetMapping("/me/separations")
    suspend fun mine() = service.mine()

    @PostMapping("/me/resignation") @ResponseStatus(HttpStatus.CREATED)
    suspend fun resign(@RequestBody req: ResignationRequest) = service.resign(req.typeId, req.lastWorkingDay, req.reason)

    @PostMapping("/separations/{id}/approve")
    suspend fun approve(@PathVariable id: UUID, @RequestBody req: VersionedComment) = service.approve(id, req.version, req.comment)

    @PostMapping("/separations/{id}/reject")
    suspend fun reject(@PathVariable id: UUID, @RequestBody req: VersionedComment) = service.reject(id, req.version, req.comment.orEmpty())

    @PostMapping("/separations/{id}/cancel")
    suspend fun cancel(@PathVariable id: UUID, @RequestBody req: VersionedComment) = service.cancel(id, req.version, req.comment)

    @GetMapping("/separations/{id}/tasks")
    suspend fun tasks(@PathVariable id: UUID) = service.tasks(id)

    @PostMapping("/separations/{id}/tasks") @ResponseStatus(HttpStatus.CREATED)
    suspend fun addTask(@PathVariable id: UUID, @RequestBody req: SeparationTaskRequest) = service.addTask(id, req.kind, req.description)

    @PostMapping("/separations/{id}/tasks/{taskId}/complete")
    suspend fun completeTask(@PathVariable id: UUID, @PathVariable taskId: UUID, @RequestBody req: VersionedComment) =
        service.completeTask(id, taskId, req.version, req.comment)

    @GetMapping("/separations/{id}/adjustments")
    suspend fun adjustments(@PathVariable id: UUID) = service.adjustments(id)

    @PostMapping("/separations/{id}/adjustments") @ResponseStatus(HttpStatus.CREATED)
    suspend fun addAdjustment(@PathVariable id: UUID, @RequestBody req: SeparationAdjustmentRequest) =
        service.addAdjustment(id, req.kind, req.amount, req.description)

    @DeleteMapping("/separations/{id}/adjustments/{adjId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun removeAdjustment(@PathVariable id: UUID, @PathVariable adjId: UUID) = service.removeAdjustment(id, adjId)

    @GetMapping("/separations/{id}/settlement")
    suspend fun settlement(@PathVariable id: UUID) = service.settlement(id)

    @PostMapping("/separations/{id}/settlement/calculate")
    suspend fun calculate(@PathVariable id: UUID) = service.calculateSettlement(id)

    @PostMapping("/separations/{id}/settlement/approve")
    suspend fun approveSettlement(@PathVariable id: UUID, @RequestBody req: VersionedComment) = service.approveSettlement(id, req.version)

    @PostMapping("/separations/{id}/close")
    suspend fun close(@PathVariable id: UUID, @RequestBody req: VersionedComment) = service.close(id, req.version)

    @GetMapping("/turnover")
    suspend fun turnover(@RequestParam year: Int) = service.turnover(year)
}
