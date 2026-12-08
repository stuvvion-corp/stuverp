package org.stuvvion.stuverp.application.dto.request.benchmark

data class IndustryBenchmarkRequest(
    val industry: String,
    val country: String,
    val includeRiskPatterns: Boolean = true,
    val minConfidence: Double = 0.8
)
