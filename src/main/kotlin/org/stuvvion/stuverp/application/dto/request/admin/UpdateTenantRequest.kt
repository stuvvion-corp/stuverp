package org.stuvvion.stuverp.application.dto.request.admin

import jakarta.validation.constraints.NotBlank

data class UpdateTenantRequest(
    @field:NotBlank(message = "Name cannot be blank")
    val name: String
)
