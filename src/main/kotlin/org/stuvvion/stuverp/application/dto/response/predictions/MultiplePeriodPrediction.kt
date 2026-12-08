package org.stuvvion.stuverp.application.dto.response.predictions

import org.stuvvion.stuverp.application.dto.response.sales.SalesPrediction

data class MultiplePeriodPrediction(
    val companyId: String,
    val predictions: List<SalesPrediction>,
    val consensus: PredictionConsensus
)
