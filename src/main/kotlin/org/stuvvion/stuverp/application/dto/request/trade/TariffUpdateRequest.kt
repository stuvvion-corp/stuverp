package org.stuvvion.stuverp.application.dto.request.trade

data class TariffUpdateRequest(
    val tariffCode: String,
    val suggestedCategory: String? = null,
    val accountingAccount: String? = null,
    val taxCategory: String? = null
)