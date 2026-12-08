package org.stuvvion.stuverp.application.dto.request.accounting

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class AccountPatternRequest(
    @field:NotBlank(message = "The supplier name is required")
    val vendorName: String,

    @field:NotBlank(message = "The code of the account is required")
    @field:Size(min = 3, max = 20, message = "The code of the account must be between 3 and 20 characters")
    val accountCode: String,

    val description: String,

    val typicalAccounts: List<String> = emptyList()
)