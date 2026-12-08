package org.stuvvion.stuverp.application.dto.request.trade

import java.util.UUID

data class TradeRulesQueryRequest(
    val invoiceId: UUID,
    val destinationCountry: String,
    val includeComplianceCheck: Boolean = true,
    val preferAiProvider: String? = null
)