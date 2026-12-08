package org.stuvvion.stuverp.application.dto.response.predictions

data class PredictionConsensus(
    val averageGrowth: Double,
    val confidence: Double,
    val agreementLevel: String
)
