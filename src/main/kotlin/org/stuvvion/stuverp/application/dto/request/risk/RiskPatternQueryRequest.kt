package org.stuvvion.stuverp.application.dto.request.risk

import java.time.Instant

data class RiskPatternQueryRequest(
    val companyId: String,
    val startDate: Instant,
    val endDate: Instant,
    val minSeverity: String? = null
)