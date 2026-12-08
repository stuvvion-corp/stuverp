package org.stuvvion.stuverp.application.dto.request.predictions

import com.fasterxml.jackson.databind.JsonNode
import org.stuvvion.stuverp.core.enums.type.ModelType

data class PredictionRequest(
    val modelType: ModelType,
    val inputData: Map<String, JsonNode>,
    val horizon: String = "30d",
    val confidenceThreshold: Double = 0.7,
    val includeExplanation: Boolean = true,
    val includeUncertainty: Boolean = true
)
