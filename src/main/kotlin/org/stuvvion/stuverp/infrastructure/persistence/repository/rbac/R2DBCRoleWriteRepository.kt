package org.stuvvion.stuverp.infrastructure.persistence.repository.rbac

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.RoleEntity
import java.util.UUID

@Repository
class R2DBCRoleWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val db: DatabaseClient
) {

    suspend fun save(entity: RoleEntity): RoleEntity {
        val id = entity.id ?: UUID.randomUUID()
        db.sql("""
            INSERT INTO roles(id, tenant_id, name, description, is_system, is_active)
            VALUES (:id, :tenantId, :name, :description, :isSystem, :isActive)
            ON CONFLICT (id) DO UPDATE SET
                name = :name, description = :description, is_active = :isActive
        """)
            .bind("id", id)
            .run { if (entity.tenantId == null) bindNull("tenantId", UUID::class.java) else bind("tenantId", entity.tenantId) }
            .bind("name", entity.name)
            .run { if (entity.description == null) bindNull("description", String::class.java) else bind("description", entity.description) }
            .bind("isSystem", entity.isSystem)
            .bind("isActive", entity.isActive)
            .then().awaitSingleOrNull()
        return entity.copy(id = id)
    }

    suspend fun deactivate(id: UUID) {
        db.sql("UPDATE roles SET is_active = false WHERE id = :id AND is_system = false")
            .bind("id", id).then().awaitSingleOrNull()
    }
}