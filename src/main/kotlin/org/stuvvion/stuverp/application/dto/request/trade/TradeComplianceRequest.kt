package org.stuvvion.stuverp.application.dto.request.trade

data class TradeComplianceRequest(
    val originCountry: String,
    val destinationCountry: String,
    val productCodes: List<String>
)