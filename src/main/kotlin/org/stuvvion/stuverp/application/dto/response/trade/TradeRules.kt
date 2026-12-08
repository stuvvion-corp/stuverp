package org.stuvvion.stuverp.application.dto.response.trade

data class TradeRules(
    val isTradeAllowed: Boolean,
    val requiresLicense: Boolean,
    val prohibitedProducts: List<String>
)