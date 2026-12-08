package org.stuvvion.stuverp.infrastructure.persistence.repository.operations

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.BomEntity
import java.util.UUID

interface R2DBCBomReadRepository : CoroutineCrudRepository<BomEntity, UUID> {
    suspend fun findByIdAndTenantId(id: UUID, tenantId: UUID): BomEntity?
    fun findAllByTenantId(tenantId: UUID): kotlinx.coroutines.flow.Flow<BomEntity>
}