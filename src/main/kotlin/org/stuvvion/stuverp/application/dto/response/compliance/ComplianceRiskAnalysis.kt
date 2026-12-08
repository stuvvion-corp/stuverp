package org.stuvvion.stuverp.application.dto.response.compliance

import org.stuvvion.stuverp.application.dto.response.risk.HighRiskTransaction
import org.stuvvion.stuverp.application.dto.response.risk.RiskPattern
import org.stuvvion.stuverp.application.dto.response.document.DateRange
import java.time.Instant

data class ComplianceRiskAnalysis(
    val companyId: String,
    val period: DateRange,
    val riskScore: Double,
    val riskPatterns: List<RiskPattern>,
    val highRiskTransactions: List<HighRiskTransaction>,
    val auditProbability: Double,
    val recommendations: List<ComplianceRecommendation>,
    val nextReviewDate: Instant,
    val analysisDate: Instant = Instant.now()
)
