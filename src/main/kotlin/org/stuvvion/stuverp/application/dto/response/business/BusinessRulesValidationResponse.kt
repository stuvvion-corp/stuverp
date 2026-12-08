package org.stuvvion.stuverp.application.dto.response.business

import org.stuvvion.stuverp.application.dto.response.validation.ValidationError
import org.stuvvion.stuverp.application.dto.response.validation.ValidationWarning

data class BusinessRulesValidationResponse(
    val isValid: Boolean,
    val errors: List<ValidationError>,
    val warnings: List<ValidationWarning>,
    val suggestions: List<String>
)