package org.stuvvion.stuverp.application.dto.response.trade

import java.time.Instant

data class TariffCode(
    val code: String,
    val description: String,
    val parentCode: String? = null,
    val level: Int,
    val category: String,
    val unit: String? = null,
    val generalRate: Double,
    val preferentialRates: Map<String, Double> = emptyMap(),
    val restrictions: List<String> = emptyList(),
    val requiredDocuments: List<String> = emptyList(),
    val notes: String? = null,
    val lastUpdated: Instant,
    val validFrom: Instant,
    val validTo: Instant? = null
)