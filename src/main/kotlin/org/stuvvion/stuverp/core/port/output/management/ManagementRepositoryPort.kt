package org.stuvvion.stuverp.core.port.output.management

import org.stuvvion.stuverp.core.model.management.BusinessKPI

interface ManagementRepositoryPort {
    suspend fun getLatestKPIs(): List<BusinessKPI>
    suspend fun saveKPI(kpi: BusinessKPI): BusinessKPI
}