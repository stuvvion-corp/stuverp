package org.stuvvion.stuverp.application.dto.response.validation

import org.stuvvion.stuverp.core.enums.status.SeverityStatus

data class ValidationError(
    val code: String,
    val message: String,
    val field: String? = null,
    val severity: List<SeverityStatus> = listOf(SeverityStatus.HIGH)
)
