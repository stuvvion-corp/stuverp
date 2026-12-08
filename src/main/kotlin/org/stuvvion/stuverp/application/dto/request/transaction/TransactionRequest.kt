package org.stuvvion.stuverp.application.dto.request.transaction

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.stuvvion.stuverp.core.enums.type.TransactionType
import java.time.Instant

data class TransactionRequest(
    @field:NotNull(message = "The date is required")
    val date: Instant = Instant.now(),

    @field:Min(value = 0, message = "The amount must be greater than or equal to 0")
    val amount: Double,

    @field:NotBlank(message = "The currency is required")
    val currency: String,

    @field:NotNull(message = "The transaction type is required")
    val type: TransactionType,

    @field:NotBlank(message = "The counterparty is required")
    val counterparty: String,

    @field:NotBlank(message = "The description is required")
    val description: String,

    val metadata: Map<String, String> = emptyMap()
)
