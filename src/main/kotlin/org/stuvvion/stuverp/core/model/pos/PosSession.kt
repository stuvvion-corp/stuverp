package org.stuvvion.stuverp.core.model.pos

import org.stuvvion.stuverp.core.enums.status.PosSessionStatus
import java.math.BigDecimal
import java.time.Instant
import java.util.*

data class PosSession(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val cashierId: UUID,
    val openedAt: Instant = Instant.now(),
    val closedAt: Instant? = null,
    val initialCash: BigDecimal,
    val expectedCash: BigDecimal = BigDecimal.ZERO,
    val reportedCash: BigDecimal? = null,
    val discrepancy: BigDecimal = BigDecimal.ZERO,
    val status: PosSessionStatus = PosSessionStatus.OPEN
)