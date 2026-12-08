package org.stuvvion.stuverp.application.dto.response.validation

data class ValidationResult(
    val isValid: Boolean,
    val errors: List<ValidationError> = emptyList(),
    val warnings: List<ValidationWarning> = emptyList()
) {
    fun hasWarnings(): Boolean = warnings.isNotEmpty()
    fun hasErrors(): Boolean = errors.isNotEmpty()

    companion object {
        val VALID = ValidationResult(
            isValid = true,
            errors = emptyList(),
            warnings = emptyList()
        )

        val WARNING = ValidationResult(
            isValid = false,
            errors = emptyList(),
            warnings = listOf(
                ValidationWarning(
                    code = "WARN",
                    message = "Validation contains warnings",
                    severity = listOf(org.stuvvion.stuverp.core.enums.status.SeverityStatus.MEDIUM)
                )
            )
        )
    }
}