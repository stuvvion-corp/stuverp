package org.stuvvion.stuverp.application.dto.response.accounting

data class MoneyData(
    val amount: Double,
    val currency: String,
    val exchangeRateToBase: Double = 1.0
) {
    val baseAmount: Double get() = amount * exchangeRateToBase
}