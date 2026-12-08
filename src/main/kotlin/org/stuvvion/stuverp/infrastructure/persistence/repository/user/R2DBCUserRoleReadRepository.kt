package org.stuvvion.stuverp.infrastructure.persistence.repository.user

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.reactive.asFlow
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.user.UserRoleEntity
import java.time.Instant
import java.util.UUID

@Repository
class R2DBCUserRoleReadRepository(
    @Qualifier("readDatabaseClient")
    private val db: DatabaseClient
) {
    private val mapper = { row: io.r2dbc.spi.Row, _: io.r2dbc.spi.RowMetadata? ->
        UserRoleEntity(
            id = row.get("id", UUID::class.java),
            userId = row.get("user_id", UUID::class.java)!!,
            roleId = row.get("role_id", UUID::class.java)!!,
            assignedAt = row.get("assigned_at", Instant::class.java) ?: Instant.now(),
            assignedBy = row.get("assigned_by", String::class.java)
        )
    }

    fun findByRoleId(roleId: UUID): Flow<UserRoleEntity> =
        db.sql("SELECT * FROM user_roles WHERE role_id = :roleId")
            .bind("roleId", roleId)
            .map(mapper).all().asFlow()

    fun findByUserId(userId: UUID): Flow<UserRoleEntity> =
        db.sql("SELECT * FROM user_roles WHERE user_id = :userId")
            .bind("userId", userId)
            .map(mapper).all().asFlow()

    /**
     * Users holding the given role, restricted to those belonging to tenantId.
     * For a system role this naturally narrows the (potentially cross-tenant)
     * assignment down to only this tenant's users.
     */
    fun findByRoleIdAndUserTenantId(roleId: UUID, tenantId: UUID): Flow<UserRoleEntity> =
        db.sql("""
            SELECT ur.* FROM user_roles ur
            INNER JOIN users u ON u.id = ur.user_id
            WHERE ur.role_id = :roleId AND u.tenant_id = :tenantId
        """)
            .bind("roleId", roleId)
            .bind("tenantId", tenantId)
            .map(mapper).all().asFlow()
}