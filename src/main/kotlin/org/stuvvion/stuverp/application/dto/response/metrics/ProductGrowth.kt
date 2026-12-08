package org.stuvvion.stuverp.application.dto.response.metrics

data class ProductGrowth(
    val productName: String,
    val growth: Double,
    val currentSales: Double,
    val predictedSales: Double,
    val confidence: Double
)

