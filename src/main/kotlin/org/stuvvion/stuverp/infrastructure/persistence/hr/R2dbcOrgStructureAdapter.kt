package org.stuvvion.stuverp.infrastructure.persistence.hr

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOne
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.org.CostCenter
import org.stuvvion.stuverp.core.model.hr.org.OrgUnit
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.model.hr.org.Position
import org.stuvvion.stuverp.core.port.output.hr.OrgStructureRepositoryPort
import java.math.BigDecimal
import java.util.UUID

/** SQL explícito; cada sentencia filtra por tenant_id. Updates con bloqueo optimista (`version`). */
@Component
class R2dbcOrgStructureAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : OrgStructureRepositoryPort {

    // ---------------- Unidades ----------------

    override suspend fun findUnit(tenantId: UUID, id: UUID): OrgUnit? =
        db.sql("SELECT * FROM hr_org_units WHERE tenant_id = :t AND id = :id")
            .bind("t", tenantId).bind("id", id).map(::toUnit).awaitOneOrNull()

    override suspend fun listUnits(tenantId: UUID, includeInactive: Boolean): List<OrgUnit> =
        db.sql("SELECT * FROM hr_org_units WHERE tenant_id = :t ${if (includeInactive) "" else "AND active"} ORDER BY code")
            .bind("t", tenantId).map(::toUnit).flow().toList()

    override suspend fun unitCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean =
        exists("hr_org_units", tenantId, code, excludeId)

    override suspend fun countActiveChildren(tenantId: UUID, unitId: UUID): Int =
        count("SELECT COUNT(*) AS n FROM hr_org_units WHERE tenant_id = :t AND parent_id = :id AND active", tenantId, unitId)

    override suspend fun insertUnit(unit: OrgUnit) {
        db.sql(
            """INSERT INTO hr_org_units (id, tenant_id, parent_id, unit_type, code, name, description, cost_center_id,
                   manager_employee_id, active, version, created_at, updated_at)
               VALUES (:id, :t, :parent, :type, :code, :name, :descr, :cc, :mgr, :active, :version, :created, :updated)"""
        ).bind("id", unit.id).bind("t", unit.tenantId).bindUnit(unit)
            .bind("version", unit.version).bind("created", unit.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updateUnit(unit: OrgUnit, expectedVersion: Long): OrgUnit? =
        db.sql(
            """UPDATE hr_org_units SET parent_id = :parent, unit_type = :type, code = :code, name = :name, description = :descr,
                   cost_center_id = :cc, manager_employee_id = :mgr, active = :active, updated_at = :updated, version = version + 1
               WHERE id = :id AND tenant_id = :t AND version = :expected RETURNING *"""
        ).bind("id", unit.id).bind("t", unit.tenantId).bind("expected", expectedVersion).bindUnit(unit)
            .map(::toUnit).awaitOneOrNull()

    private fun DatabaseClient.GenericExecuteSpec.bindUnit(u: OrgUnit) =
        bindOrNull("parent", u.parentId, UUID::class.java).bind("type", u.type.name).bind("code", u.code).bind("name", u.name)
            .bindOrNull("descr", u.description, String::class.java).bindOrNull("cc", u.costCenterId, UUID::class.java)
            .bindOrNull("mgr", u.managerEmployeeId, UUID::class.java).bind("active", u.active)
            .bind("updated", u.updatedAt.toOffset())

    private fun toUnit(r: Readable) = OrgUnit(
        r.uuid("id"), r.uuid("tenant_id"), r.uuidOrNull("parent_id"), OrgUnitType.valueOf(r.string("unit_type")),
        r.string("code"), r.string("name"), r.stringOrNull("description"), r.uuidOrNull("cost_center_id"),
        r.uuidOrNull("manager_employee_id"), r.bool("active"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Centros de costo ----------------

    override suspend fun findCostCenter(tenantId: UUID, id: UUID): CostCenter? =
        db.sql("SELECT * FROM hr_cost_centers WHERE tenant_id = :t AND id = :id")
            .bind("t", tenantId).bind("id", id).map(::toCostCenter).awaitOneOrNull()

    override suspend fun listCostCenters(tenantId: UUID, includeInactive: Boolean): List<CostCenter> =
        db.sql("SELECT * FROM hr_cost_centers WHERE tenant_id = :t ${if (includeInactive) "" else "AND active"} ORDER BY code")
            .bind("t", tenantId).map(::toCostCenter).flow().toList()

    override suspend fun costCenterCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean =
        exists("hr_cost_centers", tenantId, code, excludeId)

    override suspend fun countActiveUnitsUsingCostCenter(tenantId: UUID, costCenterId: UUID): Int =
        count("SELECT COUNT(*) AS n FROM hr_org_units WHERE tenant_id = :t AND cost_center_id = :id AND active", tenantId, costCenterId)

    override suspend fun insertCostCenter(costCenter: CostCenter) {
        db.sql(
            """INSERT INTO hr_cost_centers (id, tenant_id, code, name, description, active, version, created_at, updated_at)
               VALUES (:id, :t, :code, :name, :descr, :active, :version, :created, :updated)"""
        ).bind("id", costCenter.id).bind("t", costCenter.tenantId).bindCostCenter(costCenter)
            .bind("version", costCenter.version).bind("created", costCenter.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updateCostCenter(costCenter: CostCenter, expectedVersion: Long): CostCenter? =
        db.sql(
            """UPDATE hr_cost_centers SET code = :code, name = :name, description = :descr, active = :active,
                   updated_at = :updated, version = version + 1
               WHERE id = :id AND tenant_id = :t AND version = :expected RETURNING *"""
        ).bind("id", costCenter.id).bind("t", costCenter.tenantId).bind("expected", expectedVersion).bindCostCenter(costCenter)
            .map(::toCostCenter).awaitOneOrNull()

    private fun DatabaseClient.GenericExecuteSpec.bindCostCenter(c: CostCenter) =
        bind("code", c.code).bind("name", c.name).bindOrNull("descr", c.description, String::class.java)
            .bind("active", c.active).bind("updated", c.updatedAt.toOffset())

    private fun toCostCenter(r: Readable) = CostCenter(
        r.uuid("id"), r.uuid("tenant_id"), r.string("code"), r.string("name"), r.stringOrNull("description"),
        r.bool("active"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Cargos ----------------

    override suspend fun findPosition(tenantId: UUID, id: UUID): Position? =
        db.sql("SELECT * FROM hr_positions WHERE tenant_id = :t AND id = :id")
            .bind("t", tenantId).bind("id", id).map(::toPosition).awaitOneOrNull()

    override suspend fun listPositions(tenantId: UUID, orgUnitId: UUID?, includeInactive: Boolean): List<Position> {
        val sql = buildString {
            append("SELECT * FROM hr_positions WHERE tenant_id = :t")
            if (orgUnitId != null) append(" AND org_unit_id = :unit")
            if (!includeInactive) append(" AND active")
            append(" ORDER BY code")
        }
        var spec = db.sql(sql).bind("t", tenantId)
        if (orgUnitId != null) spec = spec.bind("unit", orgUnitId)
        return spec.map(::toPosition).flow().toList()
    }

    override suspend fun positionCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean =
        exists("hr_positions", tenantId, code, excludeId)

    override suspend fun countActivePositionsInUnit(tenantId: UUID, unitId: UUID): Int =
        count("SELECT COUNT(*) AS n FROM hr_positions WHERE tenant_id = :t AND org_unit_id = :id AND active", tenantId, unitId)

    override suspend fun countActiveSubordinatePositions(tenantId: UUID, positionId: UUID): Int =
        count("SELECT COUNT(*) AS n FROM hr_positions WHERE tenant_id = :t AND reports_to_position_id = :id AND active", tenantId, positionId)

    override suspend fun insertPosition(position: Position) {
        db.sql(
            """INSERT INTO hr_positions (id, tenant_id, org_unit_id, code, title, description, responsibilities, requirements,
                   reports_to_position_id, headcount, salary_min, salary_max, active, version, created_at, updated_at)
               VALUES (:id, :t, :unit, :code, :title, :descr, :resp, :req, :boss, :hc, :smin, :smax, :active, :version, :created, :updated)"""
        ).bind("id", position.id).bind("t", position.tenantId).bindPosition(position)
            .bind("version", position.version).bind("created", position.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updatePosition(position: Position, expectedVersion: Long): Position? =
        db.sql(
            """UPDATE hr_positions SET org_unit_id = :unit, code = :code, title = :title, description = :descr,
                   responsibilities = :resp, requirements = :req, reports_to_position_id = :boss, headcount = :hc,
                   salary_min = :smin, salary_max = :smax, active = :active, updated_at = :updated, version = version + 1
               WHERE id = :id AND tenant_id = :t AND version = :expected RETURNING *"""
        ).bind("id", position.id).bind("t", position.tenantId).bind("expected", expectedVersion).bindPosition(position)
            .map(::toPosition).awaitOneOrNull()

    private fun DatabaseClient.GenericExecuteSpec.bindPosition(p: Position) =
        bind("unit", p.orgUnitId).bind("code", p.code).bind("title", p.title)
            .bindOrNull("descr", p.description, String::class.java).bindOrNull("resp", p.responsibilities, String::class.java)
            .bindOrNull("req", p.requirements, String::class.java).bindOrNull("boss", p.reportsToPositionId, UUID::class.java)
            .bind("hc", p.headcount).bindOrNull("smin", p.salaryMin, BigDecimal::class.java)
            .bindOrNull("smax", p.salaryMax, BigDecimal::class.java).bind("active", p.active)
            .bind("updated", p.updatedAt.toOffset())

    private fun toPosition(r: Readable) = Position(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("org_unit_id"), r.string("code"), r.string("title"),
        r.stringOrNull("description"), r.stringOrNull("responsibilities"), r.stringOrNull("requirements"),
        r.uuidOrNull("reports_to_position_id"), r.int("headcount"), r.decimalOrNull("salary_min"), r.decimalOrNull("salary_max"),
        r.bool("active"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Helpers ----------------

    private suspend fun exists(table: String, tenantId: UUID, code: String, excludeId: UUID?): Boolean {
        var spec = db.sql("SELECT COUNT(*) AS n FROM $table WHERE tenant_id = :t AND code = :code${if (excludeId != null) " AND id <> :ex" else ""}")
            .bind("t", tenantId).bind("code", code)
        if (excludeId != null) spec = spec.bind("ex", excludeId)
        return spec.map { r -> r.long("n") }.awaitOne() > 0
    }

    private suspend fun count(sql: String, tenantId: UUID, id: UUID): Int =
        db.sql(sql).bind("t", tenantId).bind("id", id).map { r -> r.long("n") }.awaitOne().toInt()
}
