package org.stuvvion.stuverp.application.dto.request.finance

import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.stuvvion.stuverp.core.enums.type.BudgetType
import java.math.BigDecimal
import java.util.UUID

data class BudgetCreateRequest(
    @field:NotNull(message = "Cost Center ID is mandatory")
    val costCenterId: UUID,
    @field:NotNull(message = "Account ID is mandatory")
    val accountId: UUID,
    @field:NotBlank(message = "Period is mandatory")
    val period: String,
    @field:NotNull(message = "Planned amount is mandatory")
    @field:DecimalMin(value = "0.0", inclusive = false, message = "Planned amount must be greater than 0")
    val plannedAmount: BigDecimal,
    val type: BudgetType = BudgetType.OPERATING
)