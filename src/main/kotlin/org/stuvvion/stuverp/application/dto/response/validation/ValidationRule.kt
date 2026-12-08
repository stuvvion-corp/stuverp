package org.stuvvion.stuverp.application.dto.response.validation

import org.stuvvion.stuverp.core.enums.status.SeverityStatus

data class ValidationRule(
    val id: String,
    val name: String,
    val description: String,
    val isActive: Boolean = true,
    val severity: List<SeverityStatus> = listOf(SeverityStatus.HIGH),
    val criteria: String
)
