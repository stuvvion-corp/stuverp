package org.stuvvion.stuverp.application.dto.response.trade

data class AlternativeCode(
    val hsCode: String,
    val description: String,
    val confidence: Double
)