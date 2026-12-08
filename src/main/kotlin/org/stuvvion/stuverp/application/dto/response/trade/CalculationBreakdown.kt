package org.stuvvion.stuverp.application.dto.response.trade

import org.stuvvion.stuverp.application.dto.response.tax.TaxDetail

data class CalculationBreakdown(
    val itemNumber: Int,
    val productDescription: String,
    val duties: List<DutyCalculation>,
    val taxes: List<TaxDetail>,
    val total: Double
)