package org.stuvvion.stuverp.application.dto.response.tax

import java.time.Instant

data class TaxRegulationSearchResult(
    val country: String,
    val taxType: String,
    val regulations: List<TaxRegulation>,
    val lastUpdated: Instant
) {
    companion object {
        fun empty(): TaxRegulationSearchResult {
            return TaxRegulationSearchResult(
                country = "",
                taxType = "",
                regulations = emptyList(),
                lastUpdated = Instant.now()
            )
        }
    }
}
