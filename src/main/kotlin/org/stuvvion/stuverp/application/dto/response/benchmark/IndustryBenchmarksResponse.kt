package org.stuvvion.stuverp.application.dto.response.benchmark

import org.stuvvion.stuverp.application.dto.response.risk.RiskPattern

data class IndustryBenchmarksResponse(
    val industry: String,
    val avgTransactionSize: Double,
    val typicalTransactionCount: Int,
    val commonRiskPatterns: List<RiskPattern>,
    val taxComplianceRate: Double = 0.95,
    val auditProbability: Double = 0.15
)