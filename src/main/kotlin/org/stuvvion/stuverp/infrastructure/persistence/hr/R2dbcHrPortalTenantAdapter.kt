package org.stuvvion.stuverp.infrastructure.persistence.hr

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.port.output.hr.HrPortalTenantPort
import java.util.UUID

@Component
class R2dbcHrPortalTenantAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrPortalTenantPort {
    override suspend fun tenantIdBySubdomain(subdomain: String): UUID? =
        db.sql("SELECT id FROM tenants WHERE subdomain = :s AND COALESCE(is_active, TRUE)").bind("s", subdomain.lowercase()).map { r -> r.uuid("id") }.awaitOneOrNull()
}
