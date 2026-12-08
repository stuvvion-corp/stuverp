package org.stuvvion.stuverp.core.model.banking

import java.util.UUID

data class ReconciliationMatch(
    val transactionId: UUID,
    val suggestedInvoiceId: UUID,
    val confidence: Double,
    val reason: String
)
