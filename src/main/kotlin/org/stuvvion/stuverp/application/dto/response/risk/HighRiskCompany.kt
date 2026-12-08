package org.stuvvion.stuverp.application.dto.response.risk

import java.time.Instant

data class HighRiskCompany(
    val companyId: String,
    val riskScore: Double,
    val auditProbability: Double,
    val highRiskPatterns: Int,
    val lastAnalysis: Instant,
    val recommendedActions: List<String>
)