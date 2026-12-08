package org.stuvvion.stuverp.infrastructure.persistence.repository.finance

import kotlinx.coroutines.flow.Flow
import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.finance.FixedAssetEntity
import java.util.UUID

interface R2DBCAssetReadRepository : CoroutineCrudRepository<FixedAssetEntity, UUID> {
    suspend fun findByIdAndTenantId(id: UUID, tenantId: UUID): FixedAssetEntity?
    fun findAllByTenantId(tenantId: UUID): Flow<FixedAssetEntity>
    fun findAllByTenantIdAndStatus(tenantId: UUID, status: String): Flow<FixedAssetEntity>
}