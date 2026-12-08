package org.stuvvion.stuverp.application.dto.response.organization

import com.fasterxml.jackson.databind.JsonNode

data class CountryRules(
    val currency: String,
    val taxRates: Map<String, JsonNode>,
    val requiredDocuments: List<String>
)