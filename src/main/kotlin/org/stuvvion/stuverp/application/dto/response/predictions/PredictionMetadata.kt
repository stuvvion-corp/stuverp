package org.stuvvion.stuverp.application.dto.response.predictions

import com.fasterxml.jackson.databind.JsonNode
import org.stuvvion.stuverp.application.dto.response.metrics.PerformanceMetrics
import org.stuvvion.stuverp.application.dto.response.document.DateRange

data class PredictionMetadata(
    val modelVersion: String,
    val trainingDataRange: DateRange,
    val predictionHorizon: String,
    val algorithm: String,
    val hyperparameters: Map<String, JsonNode>,
    val performanceMetrics: PerformanceMetrics
)
