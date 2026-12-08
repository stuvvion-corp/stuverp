package org.stuvvion.stuverp.application.dto.response.product

data class ProductClassificationSummary(
    val totalProducts: Int,
    val classified: Int,
    val failed: Int,
    val categories: Map<String, Int>,
    val averageConfidence: Double,
    val categoryDistribution: Map<String, Int>,
    val processingTime: Long
)