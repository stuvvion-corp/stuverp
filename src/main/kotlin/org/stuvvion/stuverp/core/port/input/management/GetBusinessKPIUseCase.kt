package org.stuvvion.stuverp.core.port.input.management

import java.util.UUID

interface GetBusinessKPIUseCase {
    suspend fun getGlobalDashboard(tenantId: UUID): Map<String, Any>
    suspend fun getHRMetrics(tenantId: UUID): Map<String, Any>
    suspend fun getInventoryMetrics(tenantId: UUID): Map<String, Any>
}