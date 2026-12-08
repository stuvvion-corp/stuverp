package org.stuvvion.stuverp.application.dto.response.trade

data class QuotaLimits(
    val quotaType: String,
    val limit: Double,
    val unit: String,
    val period: String,
    val used: Double = 0.0,
    val remaining: Double = 0.0
)