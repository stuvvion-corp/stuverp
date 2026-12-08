package org.stuvvion.stuverp.application.dto.request.transaction

import org.stuvvion.stuverp.core.enums.type.TransactionType
import java.time.Instant

data class TransactionSearchRequest(
    val startDate: Instant? = null,
    val endDate: Instant? = null,
    val minAmount: Double? = null,
    val maxAmount: Double? = null,
    val currency: String? = null,
    val type: TransactionType? = null,
    val counterparty: String? = null,
    val page: Int = 0,
    val size: Int = 20
)
