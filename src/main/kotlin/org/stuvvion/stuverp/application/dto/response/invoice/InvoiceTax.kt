package org.stuvvion.stuverp.application.dto.response.invoice

import org.stuvvion.stuverp.core.enums.type.TaxType

data class InvoiceTax(
    val type: TaxType,
    val rate: Double,
    val amount: Double
)
