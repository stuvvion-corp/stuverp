package org.stuvvion.stuverp.infrastructure.persistence.repository.sri

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.sri.AtsReportEntity
import java.util.UUID

interface R2DBCAtsReadRepository : CoroutineCrudRepository<AtsReportEntity, UUID> {
    suspend fun findByPeriod(period: String): AtsReportEntity?
}