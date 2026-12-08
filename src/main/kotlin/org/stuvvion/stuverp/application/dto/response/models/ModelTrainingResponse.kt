package org.stuvvion.stuverp.application.dto.response.models

import org.stuvvion.stuverp.application.dto.response.metrics.PerformanceMetrics
import org.stuvvion.stuverp.core.enums.status.OperationStatus
import org.stuvvion.stuverp.core.enums.type.ModelType

data class ModelTrainingResponse(
    val trainingId: String,
    val modelType: ModelType,
    val status: OperationStatus,
    val performance: PerformanceMetrics? = null,
    val trainingTime: Long,
    val modelVersion: String,
    val featureImportance: Map<String, Double>
)