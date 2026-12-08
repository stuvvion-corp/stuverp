package org.stuvvion.stuverp.application.dto.request.operations

import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.NotNull
import java.math.BigDecimal
import java.util.UUID

data class ProductionOrderCreateRequest(
    @field:NotNull(message = "BOM ID is mandatory")
    val bomId: UUID,
    @field:NotNull(message = "Quantity is mandatory")
    @field:DecimalMin("0.01")
    val quantity: BigDecimal
)
