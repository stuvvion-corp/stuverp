package org.stuvvion.stuverp.application.dto.response.predictions

data class PredictionValue(
    val target: String,
    val value: Double,
    val confidence: Double,
    val lowerBound: Double? = null,
    val upperBound: Double? = null,
    val unit: String? = null
)