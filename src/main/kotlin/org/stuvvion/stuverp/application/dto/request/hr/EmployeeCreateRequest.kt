package org.stuvvion.stuverp.application.dto.request.hr

import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import java.math.BigDecimal
import java.time.LocalDate

data class EmployeeCreateRequest(
    @field:NotBlank(message = "First name is mandatory")
    val firstName: String,
    @field:NotBlank(message = "Last name is mandatory")
    val lastName: String,
    @field:NotBlank(message = "Tax ID is mandatory")
    val taxId: String,
    @field:Email(message = "Invalid email format")
    val email: String?,
    @field:NotNull(message = "Base salary is mandatory")
    val baseSalary: BigDecimal,
    @field:NotNull(message = "Hiring date is mandatory")
    val hiredAt: LocalDate
)


