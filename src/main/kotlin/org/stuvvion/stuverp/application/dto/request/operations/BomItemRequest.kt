package org.stuvvion.stuverp.application.dto.request.operations

import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import java.math.BigDecimal
import java.util.UUID

data class BomItemRequest(
    @field:NotNull(message = "Component Product ID is mandatory")
    val rawProductId: UUID,

    @field:NotNull(message = "Quantity is mandatory")
    @field:Positive(message = "Quantity must be greater than zero")
    val quantity: BigDecimal,

    val unitOfMeasure: String = "UND"
)