package org.stuvvion.stuverp.application.dto.response.organization

data class BusinessDataValidationResult(
    val isValid: Boolean,
    val confidence: Double,
    val sources: List<String>,
    val warnings: List<String>
)