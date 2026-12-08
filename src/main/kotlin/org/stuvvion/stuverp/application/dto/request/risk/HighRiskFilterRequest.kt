package org.stuvvion.stuverp.application.dto.request.risk

data class HighRiskFilterRequest(
    val minRiskScore: Double = 0.7,
    val minAmount: Double? = null,
    val includeResolved: Boolean = false,
    val limit: Int = 50
)