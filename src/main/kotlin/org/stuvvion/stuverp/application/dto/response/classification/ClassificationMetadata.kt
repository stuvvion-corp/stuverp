package org.stuvvion.stuverp.application.dto.response.classification

import org.stuvvion.stuverp.core.enums.type.ClassifierType

data class ClassificationMetadata(
    val classifierType: ClassifierType,
    val aiProvider: String,
    val modelName: String,
    val featureCount: Int? = null,
    val trainingDataSize: Int? = null,
    val threshold: Double = 0.5,
    val maxPredictions: Int = 5
)
