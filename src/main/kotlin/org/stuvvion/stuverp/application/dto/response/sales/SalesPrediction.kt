package org.stuvvion.stuverp.application.dto.response.sales

import org.stuvvion.stuverp.application.dto.response.metrics.InventoryAlert
import org.stuvvion.stuverp.application.dto.response.metrics.ProductGrowth
import java.time.Instant

data class SalesPrediction(
    val companyId: String,
    val periodDays: Int,
    val predictedGrowth: Double,
    val topProducts: List<ProductGrowth>,
    val inventoryAlerts: List<InventoryAlert>,
    val riskFactors: List<String>,
    val confidence: Double,
    val period: String,
    val generatedAt: Instant = Instant.now(),
    val assumptions: List<String> = emptyList()
)
