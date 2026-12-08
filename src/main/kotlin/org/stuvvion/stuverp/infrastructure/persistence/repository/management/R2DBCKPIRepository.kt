package org.stuvvion.stuverp.infrastructure.persistence.repository.management

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.management.BusinessKPIEntity
import java.util.UUID

interface R2DBCKPIRepository : CoroutineCrudRepository<BusinessKPIEntity, UUID>