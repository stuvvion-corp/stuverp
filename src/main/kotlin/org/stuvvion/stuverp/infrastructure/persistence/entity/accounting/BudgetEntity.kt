package org.stuvvion.stuverp.infrastructure.persistence.entity.accounting

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Table("budgets")
data class BudgetEntity(
    @Id val id: UUID,
    val tenantId: UUID,
    val costCenterId: UUID,
    val accountId: UUID,
    val period: String,
    val plannedAmount: BigDecimal,
    val actualAmount: BigDecimal = BigDecimal.ZERO,
    val type: String = "OPERATING",
    val createdAt: Instant = Instant.now()
)