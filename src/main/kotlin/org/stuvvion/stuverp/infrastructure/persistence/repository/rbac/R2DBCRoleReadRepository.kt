package org.stuvvion.stuverp.infrastructure.persistence.repository.rbac

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.RoleEntity
import java.util.UUID

@Repository
class R2DBCRoleReadRepository(
    @Qualifier("readDatabaseClient") private val db: DatabaseClient
) {
    private val mapper = { row: io.r2dbc.spi.Row, _: io.r2dbc.spi.RowMetadata? ->
        RoleEntity(
            id = row.get("id", UUID::class.java)!!,
            tenantId = row.get("tenant_id", UUID::class.java),
            name = row.get("name", String::class.java)!!,
            description = row.get("description", String::class.java),
            isSystem = row.get("is_system", java.lang.Boolean::class.java) as? Boolean ?: false,
            isActive = row.get("is_active", java.lang.Boolean::class.java) as? Boolean ?: true
        )
    }

    suspend fun findById(id: UUID): RoleEntity? =
        db.sql("SELECT * FROM roles WHERE id = :id AND is_active = true")
            .bind("id", id).map(mapper).one().awaitSingleOrNull()

    /** Matches a system role by name, or a custom role owned by this tenant. */
    suspend fun findByNameInScope(name: String, tenantId: UUID): RoleEntity? =
        db.sql("""
            SELECT * FROM roles
            WHERE name = :name AND is_active = true
              AND (tenant_id IS NULL OR tenant_id = :tenantId)
        """)
            .bind("name", name)
            .bind("tenantId", tenantId)
            .map(mapper).one().awaitSingleOrNull()

    /** System roles plus the tenant's own custom roles. */
    fun findAllForTenant(tenantId: UUID): Flow<RoleEntity> =
        db.sql("""
            SELECT * FROM roles
            WHERE is_active = true
              AND (tenant_id IS NULL OR tenant_id = :tenantId)
            ORDER BY is_system DESC, name
        """)
            .bind("tenantId", tenantId)
            .map(mapper).all().asFlow()

    fun findByUserId(userId: UUID): Flow<RoleEntity> =
        db.sql("""
            SELECT r.* FROM roles r
            INNER JOIN user_roles ur ON ur.role_id = r.id
            WHERE ur.user_id = :userId AND r.is_active = true
        """).bind("userId", userId).map(mapper).all().asFlow()
}