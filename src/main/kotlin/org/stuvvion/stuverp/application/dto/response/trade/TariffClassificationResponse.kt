package org.stuvvion.stuverp.application.dto.response.trade

data class TariffClassificationResponse(
    val hsCode: String,
    val description: String,
    val confidence: Double,
    val alternativeCodes: List<AlternativeCode> = emptyList(),
    val requiredDocuments: List<String>,
    val restrictions: List<String> = emptyList()
)