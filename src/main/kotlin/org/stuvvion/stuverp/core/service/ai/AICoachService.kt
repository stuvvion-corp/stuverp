package org.stuvvion.stuverp.core.service.ai

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.port.input.management.GetAICoachUseCase
import java.util.*

@Service
class AICoachService : GetAICoachUseCase {

    override suspend fun generateDailySummary(tenantId: UUID): String {
        return "AI Summary for the Day: Sales are up 15% and BOM 'A' production is delayed by 2 hours."
    }

    override suspend fun detectAnomalies(tenantId: UUID): List<Map<String, Any>> {
        return listOf(
            mapOf("type" to "STOCK_OUT", "product" to "Harina 1kg", "impact" to "HIGH"),
            mapOf("type" to "OVERTIME", "employee" to "Juan Perez", "minutes" to 120)
        )
    }
}
