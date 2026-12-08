package org.stuvvion.stuverp.application.dto.response.classification

data class ClassificationSummary(
    val totalItems: Int,
    val processed: Int,
    val failed: Int,
    val averageConfidence: Double,
    val categoryDistribution: Map<String, Int>,
    val processingTime: Long
)
