package org.stuvvion.stuverp.application.dto.request.operations

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import java.util.UUID

data class BomCreateRequest(
    @field:NotBlank(message = "Name is mandatory")
    val name: String,

    @field:NotNull(message = "Product ID is mandatory")
    val finishedProductId: UUID,

    @field:NotNull(message = "Components are mandatory")
    val components: List<BomItemRequest>
)