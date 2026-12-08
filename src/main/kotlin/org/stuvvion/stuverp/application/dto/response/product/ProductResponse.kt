package org.stuvvion.stuverp.application.dto.response.product

import org.stuvvion.stuverp.application.dto.response.classification.AlternativeClassification
import java.time.Instant

data class ProductResponse (
    val name: String,
    val description: String,
    val sku: String? = null,
    val brand: String? = null,
    val attributes: Map<String, String> = emptyMap(),
    val additionalInfo: Map<String, String> = emptyMap(),
    val category: String? = null,
    val accountingAccount: String? = null,
    val productCode: String? = null,
    val taxCategory: String? = null,
    val tariffCode: String? = null,
    val countrySpecific: Map<String, String> = emptyMap(),
    val confidence: Double? = null,
    val alternatives: List<AlternativeClassification> = emptyList(),
    val validationMessage: String? = null,
    val lastUpdated: Instant? = null
)