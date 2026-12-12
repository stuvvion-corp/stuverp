package org.stuvvion.stuverp.infrastructure.persistence.hr

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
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
}
