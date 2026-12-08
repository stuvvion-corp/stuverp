package org.stuvvion.stuverp.core.model.finance

import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class FixedAsset(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val name: String,
    val purchaseDate: LocalDate,
    val purchasePrice: BigDecimal,
    val residualValue: BigDecimal = BigDecimal.ZERO,
    val usefulLifeMonths: Int,
    val accumulatedDepreciation: BigDecimal = BigDecimal.ZERO,
    val lastDepreciationDate: LocalDate? = null,
    val isActive: Boolean = true
)