package org.stuvvion.stuverp.application.dto.response.accounting

data class AccountSuggestion(
    val accountCode: String,
    val accountName: String,
    val confidence: Double,
    val reasoning: String,
    val amount: MoneyData,
    val description: String
)
