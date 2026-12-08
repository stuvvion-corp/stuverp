package org.stuvvion.stuverp.application.dto.response.product

import org.stuvvion.stuverp.application.dto.response.classification.AlternativeClassification

data class ProductClassificationData(
    val productName: String,
    val tariffCode: String,
    val suggestedCategory: String,
    val category: String? = null,
    val accountingAccount: String,
    val taxCategory: String,
    val productCode: String,
    val confidence: Double,
    val alternatives: List<AlternativeClassification> = emptyList(),
    val validationMessage: String? = null,
    val countrySpecific: Map<String, String> = emptyMap()
)
