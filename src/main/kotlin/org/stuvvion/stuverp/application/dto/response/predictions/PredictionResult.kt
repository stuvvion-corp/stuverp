package org.stuvvion.stuverp.application.dto.response.predictions

import com.fasterxml.jackson.databind.JsonNode
import org.stuvvion.stuverp.core.enums.type.ModelType
import java.time.Instant

data class PredictionResult(
    val predictionId: String,
    val modelType: ModelType,
    val inputFeatures: Map<String, JsonNode>,
    val predictions: List<PredictionValue>,
    val confidence: Double,
    val explanation: PredictionExplanation,
    val metadata: PredictionMetadata,
    val createdAt: Instant = Instant.now()
)
