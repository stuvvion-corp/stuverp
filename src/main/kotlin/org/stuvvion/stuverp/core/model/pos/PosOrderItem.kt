package org.stuvvion.stuverp.core.model.pos

import java.math.BigDecimal
import java.util.UUID

data class PosOrderItem(
    val productId: UUID,
    val quantity: BigDecimal,
    val unitPrice: BigDecimal,
    val taxAmount: BigDecimal
)