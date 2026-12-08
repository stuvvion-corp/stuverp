package org.stuvvion.stuverp.infrastructure.persistence.repository.accounting

import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.accounting.CostCenterEntity
import kotlinx.coroutines.reactor.awaitSingleOrNull
import java.util.UUID

@Repository
class R2DBCCostCenterWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val writeDatabaseClient: DatabaseClient
) {
    suspend fun save(entity: CostCenterEntity): CostCenterEntity {
        writeDatabaseClient.sql(
            """
            INSERT INTO cost_centers(id, tenant_id, name, code, is_active, parent_id)
            VALUES (:id, :tenantId, :name, :code, :isActive, :parentId)
            ON CONFLICT (id) DO UPDATE SET
                name = EXCLUDED.name,
                code = EXCLUDED.code,
                is_active = EXCLUDED.is_active,
                parent_id = EXCLUDED.parent_id
            """
        )
            .bind("id", entity.id)
            .bind("tenantId", entity.tenantId)
            .bind("name", entity.name)
            .bind("code", entity.code)
            .bind("isActive", entity.isActive)
            .run { if (entity.parentId == null) bindNull("parentId", UUID::class.java) else bind("parentId", entity.parentId) }
            .then()
            .awaitSingleOrNull()

        return entity
    }
}