package org.stuvvion.stuverp.application.dto.response.processing

data class ProcessingStats(
    val totalProcessed: Int,
    val successful: Int,
    val failed: Int,
    val averageConfidence: Double,
    val averageProcessingTime: Long
)