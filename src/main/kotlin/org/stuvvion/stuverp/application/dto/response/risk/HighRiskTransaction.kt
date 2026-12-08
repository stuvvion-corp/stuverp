package org.stuvvion.stuverp.application.dto.response.risk

import java.time.Instant

data class HighRiskTransaction(
    val transactionId: String,
    val date: Instant,
    val amount: Double,
    val description: String,
    val riskFactors: List<RiskFactor>,
    val suggestedAction: String
)