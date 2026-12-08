package org.stuvvion.stuverp.application.dto.response.models

data class OperationStats(
    val operation: String,
    val totalRequests: Int,
    val averageConfidence: Double,
    val averageProcessingTime: Long,
    val successRate: Double
)