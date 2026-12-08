package org.stuvvion.stuverp.core.model.procurement

import java.math.BigDecimal
import java.util.UUID

data class VendorQuote(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val rfqId: UUID,
    val vendorId: UUID,
    val amount: BigDecimal,
    val deliveryDays: Int,
    val isSelected: Boolean = false
)