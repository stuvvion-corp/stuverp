package org.stuvvion.stuverp.application.dto.response.classification

import org.stuvvion.stuverp.application.dto.response.predictions.PredictionData
import java.time.Instant

data class ClassificationResult(
    val id: String,
    val input: ClassificationInput,
    val predictions: List<PredictionData>,
    val topPrediction: PredictionData,
    val confidence: Double,
    val modelVersion: String,
    val processingTime: Long,
    val metadata: ClassificationMetadata,
    val createdAt: Instant = Instant.now()
)
