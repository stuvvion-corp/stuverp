package org.stuvvion.stuverp.core.model.accounting

import java.math.BigDecimal
import java.util.UUID

data class BudgetAlert(
    val id: UUID = UUID.randomUUID(),
    val budgetId: UUID,
    val percentageReached: BigDecimal,
    val message: String,
    val createdAt: java.time.Instant = java.time.Instant.now()
)