package org.stuvvion.stuverp.infrastructure.persistence.repository.finance

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.finance.FixedAssetEntity
import java.util.UUID

interface R2DBCAssetWriteRepository : CoroutineCrudRepository<FixedAssetEntity, UUID>