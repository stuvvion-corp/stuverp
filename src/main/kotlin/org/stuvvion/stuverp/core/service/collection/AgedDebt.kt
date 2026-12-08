package org.stuvvion.stuverp.core.service.collection

import java.math.BigDecimal
import java.util.UUID

data class AgedDebt(
    val clientId: UUID,
    val clientName: String,
    val balance30: BigDecimal = BigDecimal.ZERO,
    val balance60: BigDecimal = BigDecimal.ZERO,
    val balance90: BigDecimal = BigDecimal.ZERO,
    val balancePlus90: BigDecimal = BigDecimal.ZERO,
    val totalBalance: BigDecimal
)
