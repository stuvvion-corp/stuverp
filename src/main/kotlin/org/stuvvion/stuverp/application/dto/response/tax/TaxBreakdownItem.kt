package org.stuvvion.stuverp.application.dto.response.tax

import org.stuvvion.stuverp.core.enums.type.TaxType

data class TaxBreakdownItem(
    val name: String,
    val rate: String,
    val amount: String,
    val type: TaxType
)
