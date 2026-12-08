package org.stuvvion.stuverp.application.dto.response.tax

data class TaxRegulation(
    val name: String,
    val description: String,
    val effectiveDate: String,
    val authority: String
)
