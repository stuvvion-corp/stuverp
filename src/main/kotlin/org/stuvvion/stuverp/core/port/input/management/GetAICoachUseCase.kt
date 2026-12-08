package org.stuvvion.stuverp.core.port.input.management

import java.util.UUID

interface GetAICoachUseCase {
    suspend fun generateDailySummary(tenantId: UUID): String
    suspend fun detectAnomalies(tenantId: UUID): List<Map<String, Any>>
}