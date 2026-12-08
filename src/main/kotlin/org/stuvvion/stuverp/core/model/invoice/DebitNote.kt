package org.stuvvion.stuverp.core.model.invoice

import java.math.BigDecimal
import java.util.UUID

data class DebitNote(
    val id: UUID = UUID.randomUUID(),
    val parentInvoiceId: UUID,
    val reason: String,
    val totalAmount: BigDecimal,
    val accessKey: String? = null
)