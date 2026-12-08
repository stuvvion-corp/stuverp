package org.stuvvion.stuverp.application.dto.request.transaction

data class TransactionRiskAnalysisRequest(
    val transactionIds: List<String>,
    val includeHistoricalContext: Boolean = true,
    val sensitivityThreshold: Double? = null
)
