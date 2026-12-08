package org.stuvvion.stuverp.core.ai.model

data class ComplianceRiskResult(
    val riskLevel: String,
    val score: Double,
    val findings: List<String>,
    val recommendations: List<String>
)