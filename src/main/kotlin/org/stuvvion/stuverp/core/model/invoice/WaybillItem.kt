package org.stuvvion.stuverp.core.model.invoice

import java.math.BigDecimal

data class WaybillItem(
    val description: String,
    val quantity: BigDecimal
)
