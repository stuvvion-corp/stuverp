package org.stuvvion.stuverp.application.dto.response.trade

import java.time.Instant

data class TradeAgreement(
    val name: String,
    val countries: List<String>,
    val effectiveDate: Instant,
    val tariffReductions: Map<String, Double>,
    val rulesOfOrigin: List<String>,
    val certificateRequirements: List<String>
)