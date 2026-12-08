package org.stuvvion.stuverp.application.dto.response.classification

data class AlternativeClassification(
    val tariffCode: String,
    val description: String,
    val confidence: Double,
    val reason: String
)
