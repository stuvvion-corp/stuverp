package org.stuvvion.stuverp.infrastructure.persistence.repository.operations

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.BomComponentEntity
import java.util.UUID

interface R2DBCBomComponentReadRepository : CoroutineCrudRepository<BomComponentEntity, UUID> {
    fun findAllByBomId(bomId: UUID): kotlinx.coroutines.flow.Flow<BomComponentEntity>
}