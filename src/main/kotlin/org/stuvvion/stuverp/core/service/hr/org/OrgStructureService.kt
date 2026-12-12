package org.stuvvion.stuverp.core.service.hr.org

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.org.CostCenter
import org.stuvvion.stuverp.core.model.hr.org.OrgChartNode
import org.stuvvion.stuverp.core.model.hr.org.OrgUnit
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.model.hr.org.Position
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrEmployeeLookupPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.hr.OrgStructureRepositoryPort
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import java.math.BigDecimal
import java.util.UUID

data class OrgUnitCommand(
    val parentId: UUID?,
    val type: OrgUnitType,
    val code: String,
    val name: String,
    val description: String?,
    val costCenterId: UUID?,
    val managerEmployeeId: UUID?,
)

data class CostCenterCommand(val code: String, val name: String, val description: String?)

data class PositionCommand(
    val orgUnitId: UUID,
    val code: String,
    val title: String,
    val description: String?,
    val responsibilities: String?,
    val requirements: String?,
    val reportsToPositionId: UUID?,
    val headcount: Int,
    val salaryMin: BigDecimal?,
    val salaryMax: BigDecimal?,
)

/**
 * Estructura organizacional (sección 4.1): unidades jerárquicas, centros de costo, cargos con perfil y línea de reporte,
 * organigrama. Cada escritura: permiso ORG_WRITE, aislamiento por tenant, bloqueo optimista por versión y evento de
 * auditoría en la misma transacción.
 */
@Service
class OrgStructureService(
    private val access: HrAccessService,
    private val repo: OrgStructureRepositoryPort,
    private val employees: HrEmployeeLookupPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Unidades ----------------

    suspend fun createUnit(cmd: OrgUnitCommand): OrgUnit {
        val actor = access.require(HrPermission.ORG_WRITE)
        val ts = now()
        val unit = validateUnit(actor, null, cmd).let {
            OrgUnit(UUID.randomUUID(), actor.tenantId, cmd.parentId, cmd.type, it.code, it.name, it.description,
                cmd.costCenterId, cmd.managerEmployeeId, true, 0, ts, ts)
        }
        return uow.inTransaction {
            if (repo.unitCodeExists(actor.tenantId, unit.code, null)) throw HrConflictException("Código de unidad duplicado: ${unit.code}")
            repo.insertUnit(unit)
            audit.record(event(actor, "ORG_UNIT_CREATED", unit.id, null, unit.auditSnapshot(), ENTITY_UNIT))
            unit
        }
    }

    suspend fun updateUnit(id: UUID, expectedVersion: Long, cmd: OrgUnitCommand): OrgUnit {
        val actor = access.require(HrPermission.ORG_WRITE)
        return uow.inTransaction {
            val current = repo.findUnit(actor.tenantId, id) ?: throw HrNotFoundException("Unidad $id no existe")
            val v = validateUnit(actor, id, cmd)
            if (repo.unitCodeExists(actor.tenantId, v.code, id)) throw HrConflictException("Código de unidad duplicado: ${v.code}")
            val changed = current.copy(parentId = cmd.parentId, type = cmd.type, code = v.code, name = v.name,
                description = v.description, costCenterId = cmd.costCenterId, managerEmployeeId = cmd.managerEmployeeId,
                updatedAt = now())
            val saved = repo.updateUnit(changed, expectedVersion) ?: throw versionConflict("Unidad", id)
            audit.record(event(actor, "ORG_UNIT_UPDATED", id, current.auditSnapshot(), saved.auditSnapshot(), ENTITY_UNIT))
            saved
        }
    }

    suspend fun setUnitActive(id: UUID, expectedVersion: Long, active: Boolean): OrgUnit {
        val actor = access.require(HrPermission.ORG_WRITE)
        return uow.inTransaction {
            val current = repo.findUnit(actor.tenantId, id) ?: throw HrNotFoundException("Unidad $id no existe")
            if (current.active == active) return@inTransaction current
            if (!active) {
                if (repo.countActiveChildren(actor.tenantId, id) > 0) throw HrConflictException("La unidad tiene subunidades activas")
                if (repo.countActivePositionsInUnit(actor.tenantId, id) > 0) throw HrConflictException("La unidad tiene cargos activos")
                if (employees.countCurrentInUnit(actor.tenantId, id) > 0) throw HrConflictException("La unidad tiene colaboradores asignados")
            } else if (current.parentId != null && repo.findUnit(actor.tenantId, current.parentId)?.active != true) {
                throw HrConflictException("La unidad superior está inactiva")
            }
            val saved = repo.updateUnit(current.copy(active = active, updatedAt = now()), expectedVersion)
                ?: throw versionConflict("Unidad", id)
            audit.record(event(actor, if (active) "ORG_UNIT_ACTIVATED" else "ORG_UNIT_DEACTIVATED", id,
                current.auditSnapshot(), saved.auditSnapshot(), ENTITY_UNIT))
            saved
        }
    }

    suspend fun getUnit(id: UUID): OrgUnit {
        val actor = access.require(HrPermission.ORG_READ)
        return repo.findUnit(actor.tenantId, id) ?: throw HrNotFoundException("Unidad $id no existe")
    }

    suspend fun listUnits(includeInactive: Boolean): List<OrgUnit> {
        val actor = access.require(HrPermission.ORG_READ)
        return repo.listUnits(actor.tenantId, includeInactive)
    }

    /** Organigrama jerárquico de unidades y cargos activos. */
    suspend fun orgChart(): List<OrgChartNode> {
        val actor = access.require(HrPermission.ORG_READ)
        val units = repo.listUnits(actor.tenantId, includeInactive = false)
        val positions = repo.listPositions(actor.tenantId, null, includeInactive = false).map { it.visibleTo(actor) }
        val byParent = units.groupBy { it.parentId }
        val ids = units.mapTo(HashSet()) { it.id }
        val positionsByUnit = positions.groupBy { it.orgUnitId }
        fun build(u: OrgUnit, depth: Int): OrgChartNode {
            check(depth <= MAX_DEPTH) { "Jerarquía organizacional demasiado profunda" }
            return OrgChartNode(u, positionsByUnit[u.id].orEmpty().sortedBy { it.code },
                byParent[u.id].orEmpty().sortedBy { it.code }.map { build(it, depth + 1) })
        }
        return units.filter { it.parentId == null || it.parentId !in ids }.sortedBy { it.code }.map { build(it, 0) }
    }

    private suspend fun validateUnit(actor: HrActor, selfId: UUID?, cmd: OrgUnitCommand): Normalized {
        val n = Normalized(normalizeCode(cmd.code), requireName(cmd.name, "name"), optionalText(cmd.description, "description"))
        if (cmd.type == OrgUnitType.COMPANY && cmd.parentId != null) throw HrValidationException("Una unidad COMPANY no puede tener unidad superior")
        if (cmd.type != OrgUnitType.COMPANY && cmd.parentId == null) throw HrValidationException("La unidad ${cmd.type} requiere unidad superior")
        cmd.parentId?.let { parentId ->
            val parent = repo.findUnit(actor.tenantId, parentId) ?: throw HrValidationException("Unidad superior $parentId no existe")
            if (!parent.active) throw HrValidationException("La unidad superior está inactiva")
            if (selfId != null) ensureNoUnitCycle(actor.tenantId, selfId, parentId)
        }
        cmd.costCenterId?.let {
            val cc = repo.findCostCenter(actor.tenantId, it) ?: throw HrValidationException("Centro de costo $it no existe")
            if (!cc.active) throw HrValidationException("Centro de costo inactivo")
        }
        cmd.managerEmployeeId?.let {
            if (!employees.exists(actor.tenantId, it)) throw HrValidationException("Responsable (empleado) $it no existe")
        }
        return n
    }

    private suspend fun ensureNoUnitCycle(tenantId: UUID, selfId: UUID, newParentId: UUID) {
        var cursor: UUID? = newParentId
        var depth = 0
        while (cursor != null) {
            if (cursor == selfId) throw HrValidationException("La unidad no puede depender de sí misma ni de una subunidad suya")
            if (++depth > MAX_DEPTH) throw HrValidationException("Jerarquía organizacional demasiado profunda")
            cursor = repo.findUnit(tenantId, cursor)?.parentId
        }
    }

    // ---------------- Centros de costo ----------------

    suspend fun createCostCenter(cmd: CostCenterCommand): CostCenter {
        val actor = access.require(HrPermission.ORG_WRITE)
        val ts = now()
        val cc = CostCenter(UUID.randomUUID(), actor.tenantId, normalizeCode(cmd.code), requireName(cmd.name, "name"),
            optionalText(cmd.description, "description"), true, 0, ts, ts)
        return uow.inTransaction {
            if (repo.costCenterCodeExists(actor.tenantId, cc.code, null)) throw HrConflictException("Código de centro de costo duplicado: ${cc.code}")
            repo.insertCostCenter(cc)
            audit.record(event(actor, "COST_CENTER_CREATED", cc.id, null, cc.auditSnapshot(), ENTITY_COST_CENTER))
            cc
        }
    }

    suspend fun updateCostCenter(id: UUID, expectedVersion: Long, cmd: CostCenterCommand): CostCenter {
        val actor = access.require(HrPermission.ORG_WRITE)
        val code = normalizeCode(cmd.code)
        val name = requireName(cmd.name, "name")
        val description = optionalText(cmd.description, "description")
        return uow.inTransaction {
            val current = repo.findCostCenter(actor.tenantId, id) ?: throw HrNotFoundException("Centro de costo $id no existe")
            if (repo.costCenterCodeExists(actor.tenantId, code, id)) throw HrConflictException("Código de centro de costo duplicado: $code")
            val saved = repo.updateCostCenter(current.copy(code = code, name = name, description = description, updatedAt = now()), expectedVersion)
                ?: throw versionConflict("Centro de costo", id)
            audit.record(event(actor, "COST_CENTER_UPDATED", id, current.auditSnapshot(), saved.auditSnapshot(), ENTITY_COST_CENTER))
            saved
        }
    }

    suspend fun setCostCenterActive(id: UUID, expectedVersion: Long, active: Boolean): CostCenter {
        val actor = access.require(HrPermission.ORG_WRITE)
        return uow.inTransaction {
            val current = repo.findCostCenter(actor.tenantId, id) ?: throw HrNotFoundException("Centro de costo $id no existe")
            if (current.active == active) return@inTransaction current
            if (!active && repo.countActiveUnitsUsingCostCenter(actor.tenantId, id) > 0) {
                throw HrConflictException("El centro de costo está asignado a unidades activas")
            }
            val saved = repo.updateCostCenter(current.copy(active = active, updatedAt = now()), expectedVersion)
                ?: throw versionConflict("Centro de costo", id)
            audit.record(event(actor, if (active) "COST_CENTER_ACTIVATED" else "COST_CENTER_DEACTIVATED", id,
                current.auditSnapshot(), saved.auditSnapshot(), ENTITY_COST_CENTER))
            saved
        }
    }

    suspend fun listCostCenters(includeInactive: Boolean): List<CostCenter> {
        val actor = access.require(HrPermission.ORG_READ)
        return repo.listCostCenters(actor.tenantId, includeInactive)
    }

    // ---------------- Cargos ----------------

    suspend fun createPosition(cmd: PositionCommand): Position {
        val actor = access.require(HrPermission.ORG_WRITE)
        val ts = now()
        val v = validatePosition(actor, null, cmd)
        val p = Position(UUID.randomUUID(), actor.tenantId, cmd.orgUnitId, v.code, v.name, v.description,
            optionalText(cmd.responsibilities, "responsibilities"), optionalText(cmd.requirements, "requirements"),
            cmd.reportsToPositionId, cmd.headcount, cmd.salaryMin, cmd.salaryMax, true, 0, ts, ts)
        return uow.inTransaction {
            if (repo.positionCodeExists(actor.tenantId, p.code, null)) throw HrConflictException("Código de cargo duplicado: ${p.code}")
            repo.insertPosition(p)
            audit.record(event(actor, "POSITION_CREATED", p.id, null, p.auditSnapshot(), ENTITY_POSITION))
            p.visibleTo(actor)
        }
    }

    suspend fun updatePosition(id: UUID, expectedVersion: Long, cmd: PositionCommand): Position {
        val actor = access.require(HrPermission.ORG_WRITE)
        return uow.inTransaction {
            val current = repo.findPosition(actor.tenantId, id) ?: throw HrNotFoundException("Cargo $id no existe")
            val v = validatePosition(actor, id, cmd)
            // Sin COMPENSATION_WRITE la banda llega enmascarada (null) y se conserva; cualquier otro valor distinto se rechaza.
            val canBand = actor.can(HrPermission.COMPENSATION_WRITE)
            val salaryMin = if (canBand) cmd.salaryMin else (cmd.salaryMin ?: current.salaryMin)
            val salaryMax = if (canBand) cmd.salaryMax else (cmd.salaryMax ?: current.salaryMax)
            if (!canBand && (!sameAmount(salaryMin, current.salaryMin) || !sameAmount(salaryMax, current.salaryMax))) {
                throw HrForbiddenException("Permiso requerido: ${HrPermission.COMPENSATION_WRITE}")
            }
            if (repo.positionCodeExists(actor.tenantId, v.code, id)) throw HrConflictException("Código de cargo duplicado: ${v.code}")
            val changed = current.copy(orgUnitId = cmd.orgUnitId, code = v.code, title = v.name, description = v.description,
                responsibilities = optionalText(cmd.responsibilities, "responsibilities"),
                requirements = optionalText(cmd.requirements, "requirements"), reportsToPositionId = cmd.reportsToPositionId,
                headcount = cmd.headcount, salaryMin = salaryMin, salaryMax = salaryMax, updatedAt = now())
            val saved = repo.updatePosition(changed, expectedVersion) ?: throw versionConflict("Cargo", id)
            audit.record(event(actor, "POSITION_UPDATED", id, current.auditSnapshot(), saved.auditSnapshot(), ENTITY_POSITION))
            saved.visibleTo(actor)
        }
    }

    suspend fun setPositionActive(id: UUID, expectedVersion: Long, active: Boolean): Position {
        val actor = access.require(HrPermission.ORG_WRITE)
        return uow.inTransaction {
            val current = repo.findPosition(actor.tenantId, id) ?: throw HrNotFoundException("Cargo $id no existe")
            if (current.active == active) return@inTransaction current.visibleTo(actor)
            if (!active && repo.countActiveSubordinatePositions(actor.tenantId, id) > 0) {
                throw HrConflictException("Hay cargos activos que reportan a este cargo")
            }
            if (!active && employees.countCurrentInPosition(actor.tenantId, id) > 0) {
                throw HrConflictException("El cargo tiene colaboradores asignados")
            }
            if (active && repo.findUnit(actor.tenantId, current.orgUnitId)?.active != true) {
                throw HrConflictException("La unidad del cargo está inactiva")
            }
            val saved = repo.updatePosition(current.copy(active = active, updatedAt = now()), expectedVersion)
                ?: throw versionConflict("Cargo", id)
            audit.record(event(actor, if (active) "POSITION_ACTIVATED" else "POSITION_DEACTIVATED", id,
                current.auditSnapshot(), saved.auditSnapshot(), ENTITY_POSITION))
            saved.visibleTo(actor)
        }
    }

    suspend fun getPosition(id: UUID): Position {
        val actor = access.require(HrPermission.ORG_READ)
        return (repo.findPosition(actor.tenantId, id) ?: throw HrNotFoundException("Cargo $id no existe")).visibleTo(actor)
    }

    suspend fun listPositions(orgUnitId: UUID?, includeInactive: Boolean): List<Position> {
        val actor = access.require(HrPermission.ORG_READ)
        return repo.listPositions(actor.tenantId, orgUnitId, includeInactive).map { it.visibleTo(actor) }
    }

    private suspend fun validatePosition(actor: HrActor, selfId: UUID?, cmd: PositionCommand): Normalized {
        val n = Normalized(normalizeCode(cmd.code), requireName(cmd.title, "title"), optionalText(cmd.description, "description"))
        if (cmd.headcount !in 1..MAX_HEADCOUNT) throw HrValidationException("headcount debe estar entre 1 y $MAX_HEADCOUNT")
        if (cmd.salaryMin != null && cmd.salaryMin.signum() < 0) throw HrValidationException("salaryMin no puede ser negativo")
        if (cmd.salaryMax != null && cmd.salaryMax.signum() < 0) throw HrValidationException("salaryMax no puede ser negativo")
        if (cmd.salaryMin != null && cmd.salaryMax != null && cmd.salaryMin > cmd.salaryMax) throw HrValidationException("salaryMin no puede superar salaryMax")
        if ((cmd.salaryMin != null || cmd.salaryMax != null) && selfId == null && !actor.can(HrPermission.COMPENSATION_WRITE)) {
            throw HrForbiddenException("Permiso requerido: ${HrPermission.COMPENSATION_WRITE}")
        }
        val unit = repo.findUnit(actor.tenantId, cmd.orgUnitId) ?: throw HrValidationException("Unidad ${cmd.orgUnitId} no existe")
        if (!unit.active) throw HrValidationException("La unidad del cargo está inactiva")
        cmd.reportsToPositionId?.let { bossId ->
            val boss = repo.findPosition(actor.tenantId, bossId) ?: throw HrValidationException("Cargo superior $bossId no existe")
            if (!boss.active) throw HrValidationException("El cargo superior está inactivo")
            if (selfId != null) {
                var cursor: UUID? = bossId
                var depth = 0
                while (cursor != null) {
                    if (cursor == selfId) throw HrValidationException("La línea de reporte forma un ciclo")
                    if (++depth > MAX_DEPTH) throw HrValidationException("Línea de reporte demasiado profunda")
                    cursor = repo.findPosition(actor.tenantId, cursor)?.reportsToPositionId
                }
            }
        }
        return n
    }

    /** Permiso por campo: sin COMPENSATION_READ no se expone la banda salarial. */
    private fun Position.visibleTo(actor: HrActor) =
        if (actor.can(HrPermission.COMPENSATION_READ)) this else copy(salaryMin = null, salaryMax = null)

    private data class Normalized(val code: String, val name: String, val description: String?)

    companion object {
        const val ENTITY_UNIT = "ORG_UNIT"
        const val ENTITY_COST_CENTER = "COST_CENTER"
        const val ENTITY_POSITION = "POSITION"
        const val MAX_DEPTH = 50
        const val MAX_HEADCOUNT = 100_000
        private val CODE = Regex("^[A-Z0-9][A-Z0-9._-]{0,29}$")

        fun normalizeCode(raw: String): String {
            val c = raw.trim().uppercase()
            if (!CODE.matches(c)) throw HrValidationException("code inválido: use 1-30 caracteres A-Z, 0-9, '.', '_' o '-'")
            return c
        }

        fun requireName(raw: String, field: String): String {
            val v = raw.trim()
            if (v.isEmpty() || v.length > 150) throw HrValidationException("$field es obligatorio (máx. 150 caracteres)")
            return v
        }

        fun optionalText(raw: String?, field: String, max: Int = 4000): String? {
            val v = raw?.trim()?.ifEmpty { null } ?: return null
            if (v.length > max) throw HrValidationException("$field excede $max caracteres")
            return v
        }

        private fun sameAmount(a: BigDecimal?, b: BigDecimal?) = if (a == null || b == null) a == b else a.compareTo(b) == 0

        private fun versionConflict(what: String, id: UUID) =
            HrConflictException("$what $id fue modificado por otro usuario; recargue y reintente")
    }
}
