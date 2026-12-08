package org.stuvvion.stuverp.core.model.production

import java.math.BigDecimal
import java.util.UUID

data class BOMComponent(
    val rawProductId: UUID,
    val quantity: BigDecimal,
    val unitOfMeasure: String
)