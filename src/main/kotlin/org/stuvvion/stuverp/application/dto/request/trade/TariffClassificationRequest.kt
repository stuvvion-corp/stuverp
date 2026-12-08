package org.stuvvion.stuverp.application.dto.request.trade

data class TariffClassificationRequest(
    val productDescription: String,
    val countryOrigin: String,
    val destinationCountry: String,
    val includeAlternatives: Boolean = true,
    val additionalContext: Map<String, String> = emptyMap()
)