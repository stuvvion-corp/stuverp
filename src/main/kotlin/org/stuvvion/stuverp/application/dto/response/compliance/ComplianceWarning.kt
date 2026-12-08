package org.stuvvion.stuverp.application.dto.response.compliance

import org.stuvvion.stuverp.core.enums.status.SeverityStatus

data class ComplianceWarning(
    val code: String,
    val message: String,
    val severity: SeverityStatus,
    val suggestedAction: String? = null
)
