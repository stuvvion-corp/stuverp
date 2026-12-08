package org.stuvvion.stuverp.application.dto.request.trade

import org.stuvvion.stuverp.application.dto.response.trade.CustomsItem

data class CustomsCalculationRequest(
    val items: List<CustomsItem>,
    val incoterm: String,
    val transportMode: String,
    val importerCountry: String,
    val exporterCountry: String
)