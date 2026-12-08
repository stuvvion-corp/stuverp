package org.stuvvion.stuverp.infrastructure.persistence.adapters

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.management.BusinessKPI
import org.stuvvion.stuverp.core.port.output.management.ManagementRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.entity.management.BusinessKPIEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.management.R2DBCKPIRepository
import java.util.*

@Component
class ManagementPersistenceAdapter(
    private val kpiRepository: R2DBCKPIRepository
) : ManagementRepositoryPort {

    override suspend fun getLatestKPIs(): List<BusinessKPI> {
        return kpiRepository.findAll()
            .map { it.toDomain() }
            .toList()
    }

    override suspend fun saveKPI(kpi: BusinessKPI): BusinessKPI {
        val saved = kpiRepository.save(kpi.toEntity())
        return saved.toDomain()
    }

    private fun BusinessKPIEntity.toDomain() = BusinessKPI(
        id = id,
        name = name,
        value = kpiValue,
        measuredAt = measuredAt
    )

    private fun BusinessKPI.toEntity() = BusinessKPIEntity(
        id = id,
        name = name,
        kpiValue = value,
        measuredAt = measuredAt
    )
}