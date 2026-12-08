package org.stuvvion.stuverp.infrastructure.persistence.repository.rbac

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.PermissionEntity
import java.util.UUID

@Repository
class R2DBCPermissionReadRepository(
    @Qualifier("readDatabaseClient") private val db: DatabaseClient
) {
    private val mapper = { row: io.r2dbc.spi.Row, _: io.r2dbc.spi.RowMetadata? ->
        PermissionEntity(
            id = row.get("id", UUID::class.java)!!,
            code = row.get("code", String::class.java)!!,
            name = row.get("name", String::class.java)!!,
            module = row.get("module", String::class.java) ?: "GENERAL",
            description = row.get("description", String::class.java),
            isSystem = row.get("is_system", java.lang.Boolean::class.java) as? Boolean ?: false,
            isActive = row.get("is_active", java.lang.Boolean::class.java) as? Boolean ?: true
        )
    }

    suspend fun findById(id: UUID): PermissionEntity? =
        db.sql("SELECT * FROM permissions WHERE id = :id AND is_active = true")
            .bind("id", id).map(mapper).one().awaitSingleOrNull()

    fun findAll(): Flow<PermissionEntity> =
        db.sql("SELECT * FROM permissions WHERE is_active = true ORDER BY module, name")
            .map(mapper).all().asFlow()

    fun findByModule(module: String): Flow<PermissionEntity> =
        db.sql("SELECT * FROM permissions WHERE module = :module AND is_active = true ORDER BY name")
            .bind("module", module).map(mapper).all().asFlow()

    fun findByRoleId(roleId: UUID): Flow<PermissionEntity> =
        db.sql("""
            SELECT p.* FROM permissions p
            INNER JOIN role_permissions rp ON rp.permission_id = p.id
            WHERE rp.role_id = :roleId AND p.is_active = true
        """).bind("roleId", roleId).map(mapper).all().asFlow()
}