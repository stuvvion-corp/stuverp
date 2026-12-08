package org.stuvvion.stuverp.application.dto.request.admin

import jakarta.validation.constraints.NotBlank

data class SuspendTenantRequest(
    @field:NotBlank(message = "A suspension reason is required")
    val reason: String
)