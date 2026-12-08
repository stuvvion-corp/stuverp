package org.stuvvion.stuverp.application.dto.response.tax

data class TaxDetail(
    val type: String,
    val rate: Double,
    val taxableBase: Double? = null,
    val amount: Double? = null,
    val description: String? = null,
    val isExempt: Boolean = false,
    val isRetention: Boolean = false
)
