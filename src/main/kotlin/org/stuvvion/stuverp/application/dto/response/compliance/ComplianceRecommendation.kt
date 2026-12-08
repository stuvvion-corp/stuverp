package org.stuvvion.stuverp.application.dto.response.compliance

import org.stuvvion.stuverp.core.enums.status.SeverityStatus

data class ComplianceRecommendation(
    val code: String,
    val description: String,
    val priority: SeverityStatus,
    val estimatedEffort: String,
    val suggestedDeadline: String? = null
)
