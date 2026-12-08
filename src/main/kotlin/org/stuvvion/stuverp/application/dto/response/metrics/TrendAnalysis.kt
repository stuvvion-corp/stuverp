package org.stuvvion.stuverp.application.dto.response.metrics

import org.stuvvion.stuverp.core.enums.TrendDirection

data class TrendAnalysis(
    val direction: TrendDirection,
    val strength: Double,
    val duration: String,
    val confidence: Double
)