package org.stuvvion.stuverp.application.dto.response.risk

data class RiskFactor(
    val factor: String,
    val impact: Double,
    val probability: Double,
    val timeFrame: String
)