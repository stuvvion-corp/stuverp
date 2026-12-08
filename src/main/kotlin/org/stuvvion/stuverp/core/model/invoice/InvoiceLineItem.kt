package org.stuvvion.stuverp.core.model.invoice

import org.stuvvion.stuverp.core.enums.type.TaxType
import java.math.BigDecimal
import java.util.UUID

data class InvoiceLineItem(
    val id: UUID = UUID.randomUUID(),
    val description: String,
    val quantity: BigDecimal,
    val unitPrice: BigDecimal,
    val discount: BigDecimal = BigDecimal.ZERO,
    val taxType: TaxType = TaxType.IVA_15,
    val subtotal: BigDecimal = quantity.multiply(unitPrice).subtract(discount)
)