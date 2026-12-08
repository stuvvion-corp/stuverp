package org.stuvvion.stuverp.application.dto.request.company

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class CompanyCreateRequest(
    @field:NotBlank(message = "Legal name is required")
    @field:Size(min = 2, max = 200, message = "Legal name must be between 2 and 200 characters")
    val legalName: String,

    @field:NotBlank(message = "Tax ID is required")
    @field:Size(min = 5, max = 30, message = "Tax ID must be between 5 and 30 characters")
    val taxId: String,

    @field:Size(max = 500)
    val address: String? = null
)
