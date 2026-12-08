package org.stuvvion.stuverp.infrastructure.persistence.repository.pos

import kotlinx.coroutines.flow.Flow
import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.pos.PosOrderItemEntity
import java.util.UUID

interface R2DBCPosOrderItemRepository : CoroutineCrudRepository<PosOrderItemEntity, UUID> {
    fun findByOrderId(orderId: UUID): Flow<PosOrderItemEntity>
}