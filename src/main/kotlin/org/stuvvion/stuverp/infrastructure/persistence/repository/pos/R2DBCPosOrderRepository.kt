package org.stuvvion.stuverp.infrastructure.persistence.repository.pos

import kotlinx.coroutines.flow.Flow
import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.pos.PosOrderEntity
import java.util.UUID

interface R2DBCPosOrderRepository : CoroutineCrudRepository<PosOrderEntity, UUID> {
    fun findBySessionId(sessionId: UUID): Flow<PosOrderEntity>
}