package org.stuvvion.stuverp.application.dto.response.metrics

data class KeyFactor(
    val factor: String,
    val impact: Double,
    val explanation: String,
    val evidence: List<String> = emptyList()
)