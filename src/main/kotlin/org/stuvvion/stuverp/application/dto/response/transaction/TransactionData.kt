package org.stuvvion.stuverp.application.dto.response.transaction

import org.stuvvion.stuverp.core.enums.type.TransactionType
import java.time.Instant

data class TransactionData(
    val id: String,
    val date: Instant,
    val amount: Double,
    val currency: String,
    val type: TransactionType,
    val counterparty: String,
    val description: String,
    val metadata: Map<String, String> = emptyMap()
)