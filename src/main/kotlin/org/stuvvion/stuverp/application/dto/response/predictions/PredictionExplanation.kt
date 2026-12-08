package org.stuvvion.stuverp.application.dto.response.predictions

import org.stuvvion.stuverp.application.dto.response.metrics.KeyFactor
import org.stuvvion.stuverp.application.dto.response.metrics.TrendAnalysis

data class PredictionExplanation(
    val keyFactors: List<KeyFactor>,
    val featureImportance: Map<String, Double>,
    val trendAnalysis: TrendAnalysis,
    val limitations: List<String> = emptyList()
)
