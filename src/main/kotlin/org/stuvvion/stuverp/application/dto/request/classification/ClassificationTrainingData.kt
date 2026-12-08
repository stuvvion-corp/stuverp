package org.stuvvion.stuverp.application.dto.request.classification

data class ClassificationTrainingData(
    val features: List<Double>,
    val label: String,
    val weight: Double = 1.0,
    val metadata: Map<String, String> = emptyMap()
)
