package org.stuvvion.stuverp.core.model.pos

import org.stuvvion.stuverp.core.enums.type.PaymentType
import java.math.BigDecimal

data class PosOrderPayment(
    val type: PaymentType,
    val amountPaid: BigDecimal,
    val changeAmount: BigDecimal = BigDecimal.ZERO
)
