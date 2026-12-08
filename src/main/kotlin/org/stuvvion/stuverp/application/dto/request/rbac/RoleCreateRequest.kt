package org.stuvvion.stuverp.application.dto.request.rbac

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

data class RoleCreateRequest(
    @field:NotBlank(message = "Role name is required")
    @field:Size(min = 2, max = 50)
    @field:Pattern(regexp = "^ROLE_[A-Z_]+\$", message = "Role name must start with ROLE_ and contain only uppercase letters and underscores")
    val name: String,

    @field:Size(max = 300)
    val description: String? = null
)
