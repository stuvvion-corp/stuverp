package org.stuvvion.stuverp.core.model.banking

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class BankStatement(
    val id: UUID = UUID.randomUUID(),

    val bankAccountId: UUID,
    val startDate: Instant,
    val endDate: Instant,
    val startingBalance: BigDecimal,
    val endingBalance: BigDecimal,
    val createdAt: Instant = Instant.now()
)