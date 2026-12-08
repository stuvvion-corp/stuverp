package org.stuvvion.stuverp.application.dto.response.metrics

import java.time.Instant

data class PerformanceMetrics(
    val mae: Double,
    val mse: Double,
    val rmse: Double,
    val r2: Double,
    val mape: Double,
    val lastUpdated: Instant = Instant.now()
)