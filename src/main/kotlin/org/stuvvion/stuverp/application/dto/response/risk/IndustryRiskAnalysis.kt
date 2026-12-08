package org.stuvvion.stuverp.application.dto.response.risk

import org.stuvvion.stuverp.core.enums.risk.ComparisonRisk

data class IndustryRiskAnalysis(
    val companyId: String,
    val industry: String,
    val companySize: String,
    val companyRiskScore: Double,
    val industryAverageRisk: Double,
    val riskComparison: ComparisonRisk,
    val recommendations: List<String>
)