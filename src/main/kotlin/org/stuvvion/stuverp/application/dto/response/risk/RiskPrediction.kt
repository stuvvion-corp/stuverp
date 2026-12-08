package org.stuvvion.stuverp.application.dto.response.risk

import org.stuvvion.stuverp.core.enums.risk.TypeRisk

data class RiskPrediction(
    val companyId: String,
    val riskType: TypeRisk,
    val riskScore: Double,
    val factors: List<RiskFactor>,
    val mitigationStrategies: List<String>,
    val monitoringRecommendations: List<String>,
    val predictionHorizon: String,
    val confidence: Double
)