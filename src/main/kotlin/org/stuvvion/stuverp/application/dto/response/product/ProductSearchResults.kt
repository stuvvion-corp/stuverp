package org.stuvvion.stuverp.application.dto.response.product

import java.time.Instant

data class ProductSearchResult(
    val productName: String,
    val category: String,
    val taxCategory: String,
    val descriptions: List<String>,
    val sources: List<String>,
    val confidence: Double,
    val lastUpdated: Instant
) {
    companion object {
        fun empty() = ProductSearchResult(
            productName = "",
            category = "UNKNOWN",
            taxCategory = "UNKNOWN",
            descriptions = emptyList(),
            sources = emptyList(),
            confidence = 0.0,
            lastUpdated = Instant.now()
        )
    }
}

data class TariffSearchResult(
    val productDescription: String,
    val suggestions: List<TariffSuggestion>,
    val sources: List<String>,
    val lastUpdated: Instant
) {
    companion object {
        fun empty() = TariffSearchResult(
            productDescription = "",
            suggestions = emptyList(),
            sources = emptyList(),
            lastUpdated = Instant.now()
        )
    }
}

data class TariffSuggestion(
    val country: String,
    val code: String,
    val description: String,
    val confidence: Double
)