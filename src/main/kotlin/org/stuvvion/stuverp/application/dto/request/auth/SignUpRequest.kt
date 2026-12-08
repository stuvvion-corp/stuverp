package org.stuvvion.stuverp.application.dto.request.auth

import org.stuvvion.stuverp.shared.validation.RegexPatterns
import io.konform.validation.Validation
import io.konform.validation.ValidationResult
import io.konform.validation.constraints.maxLength
import io.konform.validation.constraints.minLength
import io.konform.validation.constraints.pattern
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.stuvvion.stuverp.application.dto.request.organization.OrganizationRequest
import org.stuvvion.stuverp.shared.validation.Validatable

data class SignUpRequest(
    val username: String? = null,
    @field:NotBlank(message = "First name is required")
    val firstName: String,
    @field:NotBlank(message = "Last name is required")
    val lastName: String,
    val enterpriseId: String? = null,
    val organization: OrganizationRequest? = null,
    @field:NotBlank(message = "Email is required")
    @field:Email(message = "Invalid email format")
    val email: String,
    @field:NotBlank(message = "Password is required")
    @field:Size(min = 8, max = 100, message = "Password must be between 8 and 100 characters")
    val password: String,
) : Validatable<SignUpRequest> {
    override suspend fun validate(): ValidationResult<SignUpRequest> =
        Validation {
            SignUpRequest::email {
                pattern(RegexPatterns.EMAIL_PATTERN) hint "Please provide a valid email address"
            }
            SignUpRequest::password {
                minLength(8) hint "Password min length is 8 characters"
                maxLength(100) hint "Password max length is 100 characters"
                pattern(RegexPatterns.PASSWORD_PATTERN) hint "Password needs at least an uppercase character, a lowercase one and a number"
            }
        }.invoke(this)
}
