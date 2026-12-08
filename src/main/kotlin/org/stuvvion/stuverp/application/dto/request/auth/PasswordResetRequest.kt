package org.stuvvion.stuverp.application.dto.request.auth

import org.stuvvion.stuverp.shared.validation.RegexPatterns
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

data class PasswordResetRequest(
    @field:NotBlank(message = "Token is required")
    val token: String,
    @field:NotBlank(message = "Password is required")
    @field:Size(
        min = 8,
        max = 100,
        message = "Password must be between 8 and 100 characters"
    )
    @field:Pattern(
        regexp = RegexPatterns.PASSWORD_PATTERN,
        message = "Password must contain at least one uppercase letter, one lowercase letter, and one number"
    )
    val password: String
)
