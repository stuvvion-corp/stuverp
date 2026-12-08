package org.stuvvion.stuverp.application.dto.request.rbac

import jakarta.validation.constraints.NotBlank

data class UpdatePermissionRequest(
    @field:NotBlank val code: String,
    @field:NotBlank val name: String,
    @field:NotBlank val module: String,
    val description: String? = null
)