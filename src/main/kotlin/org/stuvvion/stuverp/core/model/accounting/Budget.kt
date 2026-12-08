package org.stuvvion.stuverp.core.model.accounting

import org.stuvvion.stuverp.core.enums.type.BudgetType
import java.math.BigDecimal
import java.util.*

data class Budget(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val costCenterId: UUID,
    val accountId: UUID,
    val period: String,
    val plannedAmount: BigDecimal,
    val actualAmount: BigDecimal = BigDecimal.ZERO,
    val type: BudgetType = BudgetType.OPERATING
)