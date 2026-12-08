package org.stuvvion.stuverp.application.dto.request.rbac

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

data class PermissionCreateRequest(
    @field:NotBlank(message = "Permission code is required")
    @field:Size(min = 3, max = 60)
    @field:Pattern(regexp = "^[A-Z_:]+\$", message = "Permission code must be SCREAMING_SNAKE_CASE or use colons (e.g. INVOICE:READ)")
    val code: String,

    @field:NotBlank(message = "Permission name is required")
    @field:Size(min = 2, max = 100)
    val name: String,

    @field:Size(max = 300)
    val description: String? = null
)
