package org.stuvvion.stuverp.application.dto.request.compliance

import org.stuvvion.stuverp.application.dto.response.transaction.TransactionData

data class ComplianceAnalysisRequest(
    val transactions: List<TransactionData>,
    val country: String,
    val timeWindow: TimeWindow,
    val riskScore: Double,
    val riskLevel: String,
    val recommendations: List<String>
)

