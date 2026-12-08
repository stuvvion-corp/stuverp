package org.stuvvion.stuverp.infrastructure.persistence.repository.rbac

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.rbac.PermissionEntity
import java.util.UUID

@Repository
class R2DBCPermissionWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val db: DatabaseClient
) {

    suspend fun save(entity: PermissionEntity): PermissionEntity {
        val id = entity.id ?: UUID.randomUUID()
        db.sql("""
            INSERT INTO permissions(id, code, name, module, description, is_system, is_active)
            VALUES (:id, :code, :name, :module, :description, :isSystem, :isActive)
            ON CONFLICT (id) DO UPDATE SET
                code = :code, name = :name, module = :module,
                description = :description, is_active = :isActive
        """)
            .bind("id", id)
            .bind("code", entity.code)
            .bind("name", entity.name)
            .bind("module", entity.module)
            .run { if (entity.description == null) bindNull("description", String::class.java) else bind("description", entity.description) }
            .bind("isSystem", entity.isSystem)
            .bind("isActive", entity.isActive)
            .then().awaitSingleOrNull()
        return entity.copy(id = id)
    }

    suspend fun deactivate(id: UUID) {
        db.sql("UPDATE permissions SET is_active = false WHERE id = :id AND is_system = false")
            .bind("id", id).then().awaitSingleOrNull()
    }
}