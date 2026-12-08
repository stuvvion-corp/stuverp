package org.stuvvion.stuverp.application.dto.request.risk

import org.stuvvion.stuverp.core.enums.risk.TypeRisk

data class RiskAnalysisRequest(
    val companyId: String,
    val requestedTypes: List<TypeRisk> = emptyList(),
    val includeHistoricalData: Boolean = true,
    val sensitivityThreshold: Double? = null
)