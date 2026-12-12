package org.stuvvion.stuverp.hr

import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.org.CostCenter
import org.stuvvion.stuverp.core.model.hr.org.OrgUnit
import org.stuvvion.stuverp.core.model.hr.org.Position
import org.stuvvion.stuverp.core.port.output.hr.*
import java.time.Instant
import java.util.UUID

class FakePrincipal(var principal: AuthenticatedPrincipal) : CurrentPrincipalPort {
    override suspend fun current() = principal
}

class InMemoryGrants : HrRoleGrantPort {
    val grants = mutableListOf<HrRoleGrant>()
    override suspend fun rolesOf(tenantId: UUID, userId: UUID) =
        grants.filter { it.tenantId == tenantId && it.userId == userId }.mapTo(mutableSetOf()) { it.role }
    override suspend fun list(tenantId: UUID) = grants.filter { it.tenantId == tenantId }
    override suspend fun grant(grant: HrRoleGrant): Boolean {
        if (grants.any { it.tenantId == grant.tenantId && it.userId == grant.userId && it.role == grant.role }) return false
        return grants.add(grant)
    }
    override suspend fun revoke(tenantId: UUID, userId: UUID, role: HrRole) =
        grants.removeIf { it.tenantId == tenantId && it.userId == userId && it.role == role }
}

class InMemoryAudit : HrAuditPort {
    val events = mutableListOf<HrAuditEvent>()
    override suspend fun record(event: HrAuditEvent) { events += event }
    override suspend fun find(tenantId: UUID, entityType: String?, entityId: UUID?, from: Instant?, to: Instant?, limit: Int) =
        events.filter { it.tenantId == tenantId && (entityType == null || it.entityType == entityType) && (entityId == null || it.entityId == entityId) }
            .take(limit)
}

object DirectUnitOfWork : HrUnitOfWork {
    override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
}

class FakeEmployees(val ids: MutableSet<Pair<UUID, UUID>> = mutableSetOf()) : HrEmployeeLookupPort {
    override suspend fun exists(tenantId: UUID, employeeId: UUID) = (tenantId to employeeId) in ids
}

class InMemoryOrgRepo : OrgStructureRepositoryPort {
    val units = linkedMapOf<UUID, OrgUnit>()
    val costCenters = linkedMapOf<UUID, CostCenter>()
    val positions = linkedMapOf<UUID, Position>()

    override suspend fun findUnit(tenantId: UUID, id: UUID) = units[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listUnits(tenantId: UUID, includeInactive: Boolean) =
        units.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }.sortedBy { it.code }
    override suspend fun unitCodeExists(tenantId: UUID, code: String, excludeId: UUID?) =
        units.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun countActiveChildren(tenantId: UUID, unitId: UUID) =
        units.values.count { it.tenantId == tenantId && it.parentId == unitId && it.active }
    override suspend fun insertUnit(unit: OrgUnit) { units[unit.id] = unit }
    override suspend fun updateUnit(unit: OrgUnit, expectedVersion: Long): OrgUnit? {
        val cur = findUnit(unit.tenantId, unit.id) ?: return null
        if (cur.version != expectedVersion) return null
        return unit.copy(version = expectedVersion + 1).also { units[it.id] = it }
    }

    override suspend fun findCostCenter(tenantId: UUID, id: UUID) = costCenters[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listCostCenters(tenantId: UUID, includeInactive: Boolean) =
        costCenters.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }
    override suspend fun costCenterCodeExists(tenantId: UUID, code: String, excludeId: UUID?) =
        costCenters.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun countActiveUnitsUsingCostCenter(tenantId: UUID, costCenterId: UUID) =
        units.values.count { it.tenantId == tenantId && it.costCenterId == costCenterId && it.active }
    override suspend fun insertCostCenter(costCenter: CostCenter) { costCenters[costCenter.id] = costCenter }
    override suspend fun updateCostCenter(costCenter: CostCenter, expectedVersion: Long): CostCenter? {
        val cur = findCostCenter(costCenter.tenantId, costCenter.id) ?: return null
        if (cur.version != expectedVersion) return null
        return costCenter.copy(version = expectedVersion + 1).also { costCenters[it.id] = it }
    }

    override suspend fun findPosition(tenantId: UUID, id: UUID) = positions[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listPositions(tenantId: UUID, orgUnitId: UUID?, includeInactive: Boolean) =
        positions.values.filter { it.tenantId == tenantId && (orgUnitId == null || it.orgUnitId == orgUnitId) && (includeInactive || it.active) }
    override suspend fun positionCodeExists(tenantId: UUID, code: String, excludeId: UUID?) =
        positions.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun countActivePositionsInUnit(tenantId: UUID, unitId: UUID) =
        positions.values.count { it.tenantId == tenantId && it.orgUnitId == unitId && it.active }
    override suspend fun countActiveSubordinatePositions(tenantId: UUID, positionId: UUID) =
        positions.values.count { it.tenantId == tenantId && it.reportsToPositionId == positionId && it.active }
    override suspend fun insertPosition(position: Position) { positions[position.id] = position }
    override suspend fun updatePosition(position: Position, expectedVersion: Long): Position? {
        val cur = findPosition(position.tenantId, position.id) ?: return null
        if (cur.version != expectedVersion) return null
        return position.copy(version = expectedVersion + 1).also { positions[it.id] = it }
    }
}
