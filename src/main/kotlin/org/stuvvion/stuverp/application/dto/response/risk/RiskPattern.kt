package org.stuvvion.stuverp.application.dto.response.risk

import org.stuvvion.stuverp.core.enums.risk.PatternRisk
import org.stuvvion.stuverp.core.enums.status.SeverityStatus
import java.time.Instant

data class RiskPattern(
    val patternType: PatternRisk,
    val description: String,
    val severity: SeverityStatus,
    val occurrences: Int,
    val totalAmount: Double,
    val firstOccurrence: Instant,
    val lastOccurrence: Instant
)