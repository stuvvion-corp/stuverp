package org.stuvvion.stuverp.core.model.procurement

import org.stuvvion.stuverp.core.enums.status.PurchaseOrderStatus
import java.math.BigDecimal
import java.time.Instant
import java.util.*

data class PurchaseOrder(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val vendorId: UUID,
    val sourceQuoteId: UUID? = null,
    val totalAmount: BigDecimal,
    val status: PurchaseOrderStatus = PurchaseOrderStatus.DRAFT,
    val createdAt: Instant = Instant.now(),
    val version: Long? = null
)