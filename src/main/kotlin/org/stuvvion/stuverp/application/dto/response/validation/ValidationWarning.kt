package org.stuvvion.stuverp.application.dto.response.validation

import org.stuvvion.stuverp.core.enums.status.SeverityStatus

data class ValidationWarning(
    val code: String,
    val message: String,
    val severity: List<SeverityStatus> = listOf(SeverityStatus.HIGH)
)
