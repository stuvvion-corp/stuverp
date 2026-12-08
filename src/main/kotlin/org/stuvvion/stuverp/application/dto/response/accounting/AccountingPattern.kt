package org.stuvvion.stuverp.application.dto.response.accounting

data class AccountingPattern(
    val vendorName: String,
    val accountCode: String,
    val description: String,
    val typicalAccounts: List<String>,
    val frequency: Int
)
