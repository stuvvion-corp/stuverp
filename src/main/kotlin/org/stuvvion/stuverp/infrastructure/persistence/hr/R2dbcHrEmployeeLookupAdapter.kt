package org.stuvvion.stuverp.infrastructure.persistence.hr

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOne
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.port.output.hr.HrEmployeeLookupPort
import java.util.UUID

@Component
class R2dbcHrEmployeeLookupAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrEmployeeLookupPort {
    override suspend fun exists(tenantId: UUID, employeeId: UUID): Boolean =
        db.sql("SELECT 1 AS x FROM employees WHERE id = :id AND tenant_id = :t")
            .bind("id", employeeId).bind("t", tenantId)
            .map { _ -> true }.awaitOneOrNull() ?: false

    override suspend fun countCurrentInUnit(tenantId: UUID, unitId: UUID): Int = count("org_unit_id", tenantId, unitId)

    override suspend fun countCurrentInPosition(tenantId: UUID, positionId: UUID): Int = count("position_id", tenantId, positionId)

    private suspend fun count(column: String, tenantId: UUID, id: UUID): Int =
        db.sql("SELECT COUNT(*) AS n FROM employees WHERE tenant_id = :t AND $column = :id AND status <> 'TERMINATED'")
            .bind("t", tenantId).bind("id", id).map { r -> r.long("n") }.awaitOne().toInt()
}
