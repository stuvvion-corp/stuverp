package org.stuvvion.stuverp.application.dto.request.accounting

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

data class AccountingPatternCreateRequest(
    @field:NotBlank(message = "Vendor name is required")
    @field:Size(min = 2, max = 150)
    val vendorName: String,

    @field:NotBlank(message = "Account code is required")
    @field:Size(min = 3, max = 20, message = "Account code must be between 3 and 20 characters")
    @field:Pattern(regexp = "^[A-Z0-9\\-]+\$", message = "Account code must contain only uppercase letters, numbers, and dashes")
    val accountCode: String,

    @field:Size(max = 500)
    val description: String? = null,

    val typicalAccounts: List<String> = emptyList()
)
