package org.stuvvion.stuverp.infrastructure.persistence.hr

import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.port.output.hr.HrRoleGrantPort
import java.util.UUID

@Component
class R2dbcHrRoleGrantAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrRoleGrantPort {

    override suspend fun rolesOf(tenantId: UUID, userId: UUID): Set<HrRole> =
        db.sql("SELECT role_code FROM hr_role_grants WHERE tenant_id = :t AND user_id = :u")
            .bind("t", tenantId).bind("u", userId)
            .map { r -> r.string("role_code") }.flow().toList()
            .mapNotNullTo(mutableSetOf()) { code -> HrRole.entries.firstOrNull { it.name == code } }

    override suspend fun list(tenantId: UUID): List<HrRoleGrant> {
        val known = HrRole.entries.associateBy { it.name }
        return db.sql("SELECT tenant_id, user_id, role_code, granted_by, granted_at FROM hr_role_grants WHERE tenant_id = :t ORDER BY user_id, role_code")
            .bind("t", tenantId)
            .map { r -> Row(r.uuid("tenant_id"), r.uuid("user_id"), r.string("role_code"), r.uuid("granted_by"), r.instant("granted_at")) }
            .flow().toList()
            .mapNotNull { row -> known[row.role]?.let { HrRoleGrant(row.tenantId, row.userId, it, row.grantedBy, row.grantedAt) } }
    }

    private data class Row(val tenantId: UUID, val userId: UUID, val role: String, val grantedBy: UUID, val grantedAt: java.time.Instant)

    override suspend fun grant(grant: HrRoleGrant): Boolean =
        db.sql(
            """INSERT INTO hr_role_grants (tenant_id, user_id, role_code, granted_by, granted_at)
               VALUES (:t, :u, :r, :by, :at) ON CONFLICT (tenant_id, user_id, role_code) DO NOTHING"""
        ).bind("t", grant.tenantId).bind("u", grant.userId).bind("r", grant.role.name)
            .bind("by", grant.grantedBy).bind("at", grant.grantedAt.toOffset())
            .fetch().awaitRowsUpdated() > 0

    override suspend fun revoke(tenantId: UUID, userId: UUID, role: HrRole): Boolean =
        db.sql("DELETE FROM hr_role_grants WHERE tenant_id = :t AND user_id = :u AND role_code = :r")
            .bind("t", tenantId).bind("u", userId).bind("r", role.name)
            .fetch().awaitRowsUpdated() > 0
}
