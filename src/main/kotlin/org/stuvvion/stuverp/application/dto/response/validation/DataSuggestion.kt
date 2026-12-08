package org.stuvvion.stuverp.application.dto.response.validation

data class DataSuggestion(
    val fieldName: String,
    val suggestedValue: String,
    val originalValue: String,
    val reason: String? = null,
    val confidence: Double
)
