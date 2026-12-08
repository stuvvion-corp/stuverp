package org.stuvvion.stuverp.core.model.pos

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class PosOrder(
    val id: UUID = UUID.randomUUID(),
    val sessionId: UUID,
    val totalAmount: BigDecimal,
    val discountAmount: BigDecimal = BigDecimal.ZERO,
    val items: List<PosOrderItem>,
    val payment: PosOrderPayment,
    val timestamp: Instant = Instant.now(),
    val isSyncPending: Boolean = false
)