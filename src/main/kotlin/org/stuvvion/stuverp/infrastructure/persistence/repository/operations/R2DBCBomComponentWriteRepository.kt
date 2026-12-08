package org.stuvvion.stuverp.infrastructure.persistence.repository.operations

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.BomComponentEntity
import java.util.UUID

interface R2DBCBomComponentWriteRepository : CoroutineCrudRepository<BomComponentEntity, UUID> {
    suspend fun deleteAllByBomId(bomId: UUID)
}