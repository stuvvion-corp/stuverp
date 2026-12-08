package org.stuvvion.stuverp.infrastructure.persistence.repository.operations

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.BomEntity
import java.util.UUID

interface R2DBCBomWriteRepository : CoroutineCrudRepository<BomEntity, UUID>