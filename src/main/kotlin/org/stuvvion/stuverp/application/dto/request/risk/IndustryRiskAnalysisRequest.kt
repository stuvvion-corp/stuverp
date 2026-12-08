package org.stuvvion.stuverp.application.dto.request.risk

data class IndustryRiskAnalysisRequest(
    val companyId: String,
    val industryCode: String,
    val financialYear: Int,
    val includeCompetitorData: Boolean = false
)