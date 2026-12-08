package org.stuvvion.stuverp.infrastructure.persistence.repository.tenant

import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.tenant.TenantEntity
import kotlinx.coroutines.reactor.awaitSingleOrNull
import java.util.UUID

@Repository
class R2DBCTenantWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val writeDatabaseClient: DatabaseClient
) {
    suspend fun save(entity: TenantEntity): TenantEntity {
        writeDatabaseClient.sql(
            """
            INSERT INTO tenants(id, name, database_name, created_at, is_active)
            VALUES (:id, :name, :databaseName, :createdAt, :isActive)
            ON CONFLICT (id) DO UPDATE SET
            name = :name, database_name = :databaseName, is_active = :isActive
            """
        )
            .bind("id", entity.id)
            .bind("name", entity.name)
            .bind("databaseName", entity.databaseName)
            .bind("createdAt", entity.createdAt)
            .bind("isActive", entity.isActive)
            .then()
            .awaitSingleOrNull()

        return entity
    }

    /** Admin: activate or suspend a tenant */
    suspend fun updateActiveStatus(id: UUID, isActive: Boolean) {
        writeDatabaseClient.sql(
            "UPDATE tenants SET is_active = :isActive WHERE id = :id"
        )
            .bind("isActive", isActive)
            .bind("id", id)
            .then()
            .awaitSingleOrNull()
    }

    /** Admin: rename a tenant */
    suspend fun updateName(id: UUID, name: String) {
        writeDatabaseClient.sql(
            "UPDATE tenants SET name = :name WHERE id = :id"
        )
            .bind("name", name)
            .bind("id", id)
            .then()
            .awaitSingleOrNull()
    }

    suspend fun deleteById(id: UUID) {
        writeDatabaseClient.sql("DELETE FROM tenants WHERE id = :id")
            .bind("id", id)
            .then()
            .awaitSingleOrNull()
    }
}
