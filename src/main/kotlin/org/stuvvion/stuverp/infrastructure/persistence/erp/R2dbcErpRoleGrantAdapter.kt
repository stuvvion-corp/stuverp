package org.stuvvion.stuverp.infrastructure.persistence.erp

import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.erp.ErpRoleGrant
import org.stuvvion.stuverp.core.port.output.erp.ErpRoleGrantPort
import java.time.OffsetDateTime
import java.util.UUID

@Component
class R2dbcErpRoleGrantAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : ErpRoleGrantPort {
    override suspend fun rolesOf(tenantId: UUID, userId: UUID): Set<ErpRole> =
        db.sql("SELECT role_code FROM erp_role_grants WHERE tenant_id = :t AND user_id = :u").bind("t", tenantId).bind("u", userId)
            .map { r -> r.get("role_code", String::class.java)!! }.flow().toList().mapNotNull { runCatching { ErpRole.valueOf(it) }.getOrNull() }.toSet() // un rol desconocido no otorga nada
    override suspend fun list(tenantId: UUID): List<ErpRoleGrant> =
        db.sql("SELECT user_id, role_code, granted_by, granted_at FROM erp_role_grants WHERE tenant_id = :t ORDER BY user_id, role_code").bind("t", tenantId)
            .map { r -> Row4(r.get("user_id", UUID::class.java)!!, r.get("role_code", String::class.java)!!, r.get("granted_by", UUID::class.java)!!, r.get("granted_at", OffsetDateTime::class.java)!!.toInstant()) }
            .flow().toList().mapNotNull { x -> runCatching { ErpRole.valueOf(x.role) }.getOrNull()?.let { ErpRoleGrant(tenantId, x.user, it, x.by, x.at) } }
    private data class Row4(val user: UUID, val role: String, val by: UUID, val at: java.time.Instant)
    override suspend fun grant(g: ErpRoleGrant) =
        db.sql("INSERT INTO erp_role_grants (tenant_id, user_id, role_code, granted_by) VALUES (:t, :u, :r, :g) ON CONFLICT DO NOTHING")
            .bind("t", g.tenantId).bind("u", g.userId).bind("r", g.role.name).bind("g", g.grantedBy).fetch().awaitRowsUpdated() > 0
    override suspend fun revoke(tenantId: UUID, userId: UUID, role: ErpRole) =
        db.sql("DELETE FROM erp_role_grants WHERE tenant_id = :t AND user_id = :u AND role_code = :r").bind("t", tenantId).bind("u", userId).bind("r", role.name).fetch().awaitRowsUpdated() > 0
}
