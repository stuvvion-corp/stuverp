package org.stuvvion.stuverp.core.model.hr

import java.math.BigDecimal

data class PayrollContext(
    val period: String,
    val overtimeHours: BigDecimal = BigDecimal.ZERO,
    val bonuses: BigDecimal = BigDecimal.ZERO
)