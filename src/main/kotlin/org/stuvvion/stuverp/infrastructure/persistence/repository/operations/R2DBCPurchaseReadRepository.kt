package org.stuvvion.stuverp.infrastructure.persistence.repository.operations

import kotlinx.coroutines.flow.Flow
import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.PurchaseOrderEntity
import java.util.UUID

interface R2DBCPurchaseReadRepository : CoroutineCrudRepository<PurchaseOrderEntity, UUID> {
    suspend fun findByIdAndTenantId(id: UUID, tenantId: UUID): PurchaseOrderEntity?
    fun findAllByTenantId(tenantId: UUID): Flow<PurchaseOrderEntity>
}