package org.stuvvion.stuverp.application.dto.response.compliance

import org.stuvvion.stuverp.core.enums.status.SeverityStatus

data class ComplianceRisk(
    val type: String,
    val severity: List<SeverityStatus> = listOf(SeverityStatus.HIGH),
    val description: String,
    val mitigation: String
)
