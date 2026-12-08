package org.stuvvion.stuverp.application.dto.response.models

data class ModelPerformance(
    val accuracy: Double,
    val precision: Double,
    val recall: Double,
    val f1Score: Double,
    val confusionMatrix: Map<String, Map<String, Int>>,
    val trainingTime: Long,
    val inferenceTime: Long,
    val modelSize: Long
)