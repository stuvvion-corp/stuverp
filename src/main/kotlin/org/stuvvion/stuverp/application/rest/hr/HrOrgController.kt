package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.CostCenterRequest
import org.stuvvion.stuverp.application.dto.hr.OrgUnitRequest
import org.stuvvion.stuverp.application.dto.hr.PositionRequest
import org.stuvvion.stuverp.application.dto.hr.VersionRequest
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import java.util.UUID

/** Estructura organizacional: unidades, centros de costo, cargos y organigrama. */
@RestController
@RequestMapping("/api/v1/hr/org")
class HrOrgController(private val service: OrgStructureService) {

    @PostMapping("/units") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createUnit(@RequestBody req: OrgUnitRequest) = service.createUnit(req.toCommand())

    @GetMapping("/units")
    suspend fun listUnits(@RequestParam(defaultValue = "false") includeInactive: Boolean) = service.listUnits(includeInactive)

    @GetMapping("/units/{id}")
    suspend fun getUnit(@PathVariable id: UUID) = service.getUnit(id)

    @PutMapping("/units/{id}")
    suspend fun updateUnit(@PathVariable id: UUID, @RequestBody req: OrgUnitRequest) =
        service.updateUnit(id, requireVersion(req.version), req.toCommand())

    @PostMapping("/units/{id}/deactivate")
    suspend fun deactivateUnit(@PathVariable id: UUID, @RequestBody req: VersionRequest) = service.setUnitActive(id, req.version, false)

    @PostMapping("/units/{id}/activate")
    suspend fun activateUnit(@PathVariable id: UUID, @RequestBody req: VersionRequest) = service.setUnitActive(id, req.version, true)

    @GetMapping("/chart")
    suspend fun chart() = service.orgChart()

    @PostMapping("/cost-centers") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createCostCenter(@RequestBody req: CostCenterRequest) = service.createCostCenter(req.toCommand())

    @GetMapping("/cost-centers")
    suspend fun listCostCenters(@RequestParam(defaultValue = "false") includeInactive: Boolean) = service.listCostCenters(includeInactive)

    @PutMapping("/cost-centers/{id}")
    suspend fun updateCostCenter(@PathVariable id: UUID, @RequestBody req: CostCenterRequest) =
        service.updateCostCenter(id, requireVersion(req.version), req.toCommand())

    @PostMapping("/cost-centers/{id}/deactivate")
    suspend fun deactivateCostCenter(@PathVariable id: UUID, @RequestBody req: VersionRequest) = service.setCostCenterActive(id, req.version, false)

    @PostMapping("/cost-centers/{id}/activate")
    suspend fun activateCostCenter(@PathVariable id: UUID, @RequestBody req: VersionRequest) = service.setCostCenterActive(id, req.version, true)

    @PostMapping("/positions") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createPosition(@RequestBody req: PositionRequest) = service.createPosition(req.toCommand())

    @GetMapping("/positions")
    suspend fun listPositions(
        @RequestParam(required = false) orgUnitId: UUID?,
        @RequestParam(defaultValue = "false") includeInactive: Boolean,
    ) = service.listPositions(orgUnitId, includeInactive)

    @GetMapping("/positions/{id}")
    suspend fun getPosition(@PathVariable id: UUID) = service.getPosition(id)

    @PutMapping("/positions/{id}")
    suspend fun updatePosition(@PathVariable id: UUID, @RequestBody req: PositionRequest) =
        service.updatePosition(id, requireVersion(req.version), req.toCommand())

    @PostMapping("/positions/{id}/deactivate")
    suspend fun deactivatePosition(@PathVariable id: UUID, @RequestBody req: VersionRequest) = service.setPositionActive(id, req.version, false)

    @PostMapping("/positions/{id}/activate")
    suspend fun activatePosition(@PathVariable id: UUID, @RequestBody req: VersionRequest) = service.setPositionActive(id, req.version, true)

    private fun requireVersion(v: Long?) = v ?: throw HrValidationException("version es obligatoria para actualizar")
}
