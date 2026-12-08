package org.stuvvion.stuverp.application.dto.request.operations

import java.math.BigDecimal
import java.util.UUID

data class OrderItemRequest(
    val productId: UUID,
    val quantity: BigDecimal,
    val unitPrice: BigDecimal
)
