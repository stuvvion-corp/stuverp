package org.stuvvion.stuverp.core.service.analytics

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.port.input.management.GetBusinessKPIUseCase
import java.util.*

@Service
class KPIService : GetBusinessKPIUseCase {

    override suspend fun getGlobalDashboard(tenantId: UUID): Map<String, Any> {
        return mapOf(
            "hr" to mapOf("employees" to 25, "active_shifts" to 4),
            "production" to mapOf("pending_orders" to 12, "efficiency" to "92%"),
            "finance" to mapOf("total_assets" to 150000.0)
        )
    }

    // Additional methods for backward compatibility
    override suspend fun getHRMetrics(tenantId: UUID) = mapOf("total_payroll" to 12000.0)
    override suspend fun getInventoryMetrics(tenantId: UUID) = mapOf("stock_value" to 45000.0)
}
