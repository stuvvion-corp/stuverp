package org.stuvvion.stuverp.application.dto.request.trade

data class TradeAgreementRequest(
    val countryA: String,
    val countryB: String,
    val activeOnly: Boolean = true
)