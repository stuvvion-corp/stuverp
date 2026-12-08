package org.stuvvion.stuverp.application.dto.response.trade

data class TariffSearchResponse(
    val success: Boolean,
    val classifications: List<TariffClassification>,
    val tradeAgreements: List<TradeAgreement>,
    val warnings: List<String>,
    val processingTime: Long
)