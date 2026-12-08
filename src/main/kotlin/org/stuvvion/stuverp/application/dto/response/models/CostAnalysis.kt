package org.stuvvion.stuverp.application.dto.response.models

import java.time.Instant

data class CostAnalysis(
    val totalCost: Double,
    val costByProvider: Map<String, Double>,
    val costByOperation: Map<String, Double>,
    val period: Pair<Instant, Instant>
)
