package org.stuvvion.stuverp.application.dto.response.models

data class ProviderStats(
    val provider: String,
    val totalRequests: Int,
    val averageConfidence: Double,
    val averageProcessingTime: Long,
    val totalTokens: Int,
    val totalCost: Double
)