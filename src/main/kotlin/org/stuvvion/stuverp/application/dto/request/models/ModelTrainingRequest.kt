package org.stuvvion.stuverp.application.dto.request.models

import com.fasterxml.jackson.databind.JsonNode
import org.stuvvion.stuverp.core.enums.type.ModelType

data class ModelTrainingRequest(
    val modelType: ModelType,
    val trainingData: List<Map<String, JsonNode>>,
    val targetVariable: String,
    val features: List<String>,
    val validationSplit: Double = 0.2,
    val hyperparameters: Map<String, JsonNode> = emptyMap()
)