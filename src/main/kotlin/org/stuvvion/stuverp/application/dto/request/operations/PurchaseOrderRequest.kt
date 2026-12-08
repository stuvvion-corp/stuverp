package org.stuvvion.stuverp.application.dto.request.operations

import jakarta.validation.constraints.NotNull
import java.util.UUID

data class PurchaseOrderRequest(
    @field:NotNull(message = "Provider ID is mandatory")
    val providerId: UUID,

    @field:NotNull(message = "Items are mandatory")
    val items: List<OrderItemRequest>
)