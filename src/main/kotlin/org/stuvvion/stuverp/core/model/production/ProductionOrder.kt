package org.stuvvion.stuverp.core.model.production

import org.stuvvion.stuverp.core.enums.status.ProductionStatus
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class ProductionOrder(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val bomId: UUID,
    val quantityToProduce: BigDecimal,
    val status: ProductionStatus = ProductionStatus.DRAFT,
    val actualLaborCost: BigDecimal = BigDecimal.ZERO,
    val actualOverheadCost: BigDecimal = BigDecimal.ZERO,
    val startDate: Instant? = null,
    val completionDate: Instant? = null,
    val version: Long? = null
)