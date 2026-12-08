package org.stuvvion.stuverp.application.dto.response.tax

data class TaxCalculationData(
    val subtotal: String,
    val taxRate: String,
    val taxAmount: String,
    val total: String,
    val breakdown: List<TaxBreakdownItem> = emptyList()
)
