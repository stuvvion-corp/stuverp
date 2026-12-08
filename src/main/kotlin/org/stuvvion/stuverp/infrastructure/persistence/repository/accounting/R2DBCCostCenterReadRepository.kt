package org.stuvvion.stuverp.infrastructure.persistence.repository.accounting

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.accounting.CostCenterEntity
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import java.util.UUID

@Repository
class R2DBCCostCenterReadRepository(
    @Qualifier("readDatabaseClient")
    private val readDatabaseClient: DatabaseClient
) {
    private val mapper = { row: io.r2dbc.spi.Row, _: io.r2dbc.spi.RowMetadata? ->
        CostCenterEntity(
            id = row.get("id", UUID::class.java)!!,
            tenantId = row.get("tenant_id", UUID::class.java)!!,
            name = row.get("name", String::class.java)!!,
            code = row.get("code", String::class.java)!!,
            isActive = row.get("is_active", java.lang.Boolean::class.java) as? Boolean ?: true,
            parentId = row.get("parent_id", UUID::class.java)
        )
    }

    suspend fun findById(id: UUID): CostCenterEntity? {
        return readDatabaseClient.sql("SELECT * FROM cost_centers WHERE id = :id")
            .bind("id", id)
            .map(mapper)
            .one()
            .awaitSingleOrNull()
    }

    suspend fun findAllByTenantId(tenantId: UUID, activeOnly: Boolean): List<CostCenterEntity> {
        val sql = if (activeOnly) {
            "SELECT * FROM cost_centers WHERE tenant_id = :tenantId AND is_active = true ORDER BY code"
        } else {
            "SELECT * FROM cost_centers WHERE tenant_id = :tenantId ORDER BY code"
        }
        return readDatabaseClient.sql(sql)
            .bind("tenantId", tenantId)
            .map(mapper)
            .all()
            .asFlow()
            .toList()
    }
}