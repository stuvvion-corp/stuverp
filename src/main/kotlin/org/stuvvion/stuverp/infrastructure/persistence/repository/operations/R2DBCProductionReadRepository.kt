package org.stuvvion.stuverp.infrastructure.persistence.repository.operations

import kotlinx.coroutines.flow.Flow
import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.springframework.data.repository.query.Param
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.ProductionOrderEntity
import java.util.UUID

interface R2DBCProductionReadRepository : CoroutineCrudRepository<ProductionOrderEntity, UUID> {
    suspend fun findByIdAndTenantId(id: UUID, tenantId: UUID): ProductionOrderEntity?
    fun findAllByTenantId(@Param("tenantId") tenantId: UUID): Flow<ProductionOrderEntity>
}