package org.stuvvion.stuverp.core.model.production

import java.math.BigDecimal
import java.util.*

typealias Bom = BillOfMaterials

data class BillOfMaterials(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val name: String,
    val finishedProductId: UUID,
    val components: List<BOMComponent>,
    val laborCostEstimate: BigDecimal = BigDecimal.ZERO,
    val overheadCostEstimate: BigDecimal = BigDecimal.ZERO
)