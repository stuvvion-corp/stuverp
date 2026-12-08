package org.stuvvion.stuverp.core.model.procurement

import java.math.BigDecimal
import java.util.UUID

data class PurchaseOrderItem(
    val productId: UUID,
    val quantity: BigDecimal,
    val unitPrice: BigDecimal,
    val taxAmount: BigDecimal
)
