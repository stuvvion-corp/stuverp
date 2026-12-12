package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.EmergencyContactRequest
import org.stuvvion.stuverp.application.dto.hr.HireRequest
import org.stuvvion.stuverp.application.dto.hr.PersonalDataRequest
import org.stuvvion.stuverp.application.dto.hr.ReassignRequest
import org.stuvvion.stuverp.application.dto.hr.StatusRequest
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeFilter
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeFileService
import java.util.UUID

/** Expediente del colaborador. */
@RestController
@RequestMapping("/api/v1/hr/employees")
class EmployeeFileController(private val service: EmployeeFileService) {

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    suspend fun hire(@RequestBody req: HireRequest) = service.hire(req.toCommand())

    @GetMapping
    suspend fun list(
        @RequestParam(required = false) status: EmployeeStatus?,
        @RequestParam(required = false) orgUnitId: UUID?,
        @RequestParam(required = false) positionId: UUID?,
        @RequestParam(required = false) search: String?,
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestParam(defaultValue = "0") offset: Int,
    ) = service.list(EmployeeFilter(status, orgUnitId, positionId, search, limit, offset))

    @GetMapping("/{id}")
    suspend fun get(@PathVariable id: UUID) = service.get(id)

    @PutMapping("/{id}/personal")
    suspend fun updatePersonal(@PathVariable id: UUID, @RequestBody req: PersonalDataRequest) =
        service.updatePersonal(id, req.version ?: throw HrValidationException("version es obligatoria para actualizar"), req.toData())

    @PostMapping("/{id}/assignments")
    suspend fun reassign(@PathVariable id: UUID, @RequestBody req: ReassignRequest) = service.reassign(id, req.version, req.toCommand())

    @GetMapping("/{id}/assignments")
    suspend fun history(@PathVariable id: UUID) = service.history(id)

    @PostMapping("/{id}/status")
    suspend fun status(@PathVariable id: UUID, @RequestBody req: StatusRequest) = service.changeStatus(id, req.version, req.status)

    @GetMapping("/{id}/emergency-contacts")
    suspend fun contacts(@PathVariable id: UUID) = service.contacts(id)

    @PostMapping("/{id}/emergency-contacts") @ResponseStatus(HttpStatus.CREATED)
    suspend fun addContact(@PathVariable id: UUID, @RequestBody req: EmergencyContactRequest) = service.addContact(id, req.toCommand())

    @DeleteMapping("/{id}/emergency-contacts/{contactId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun removeContact(@PathVariable id: UUID, @PathVariable contactId: UUID) = service.removeContact(id, contactId)
}
