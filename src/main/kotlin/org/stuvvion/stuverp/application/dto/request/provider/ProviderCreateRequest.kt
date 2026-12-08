package org.stuvvion.stuverp.application.dto.request.provider

import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class ProviderCreateRequest(
    @field:NotBlank(message = "Provider name is required")
    @field:Size(min = 2, max = 150, message = "Name must be between 2 and 150 characters")
    val name: String,

    @field:NotBlank(message = "Email is required")
    @field:Email(message = "Invalid email format")
    val email: String,

    @field:Size(max = 30)
    val taxId: String? = null,

    val phone: String? = null,
    val address: String? = null
)
