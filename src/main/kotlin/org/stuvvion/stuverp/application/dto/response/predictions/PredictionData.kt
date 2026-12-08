package org.stuvvion.stuverp.application.dto.response.predictions

data class PredictionData(
    val label: String? = null,
    val category: String? = null,
    val confidence: Double,
    val explanation: String? = null,
    val tags: List<String> = emptyList(),
    val metadata: Map<String, String> = emptyMap(),
    val tariffCode: String? = null,
    val accountingAccount: String? = null,
    val taxCategory: String? = null,
    val productCode: String? = null
)