package org.stuvvion.stuverp.application.dto.response.predictions

data class PredictionResponse(
    val success: Boolean,
    val prediction: PredictionResult? = null,
    val error: String? = null,
    val warnings: List<String> = emptyList(),
    val processingTime: Long
)
