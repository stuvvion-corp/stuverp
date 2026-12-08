package org.stuvvion.stuverp.application.dto.response.tax

import java.time.Instant

data class RegulatoryChange(
    val country: String,
    val description: String,
    val effectiveDate: Instant,
    val impactLevel: String
)
