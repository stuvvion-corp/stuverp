package org.stuvvion.stuverp.application.dto.request.sales

import org.stuvvion.stuverp.core.enums.sales.PredictionScenario

data class SalesPredictionRequest(
    val companyId: String,
    val horizonDays: Int = 30,
    val includeInventoryAnalysis: Boolean = true,
    val scenario: PredictionScenario = PredictionScenario.NORMAL
)