package org.stuvvion.stuverp.application.dto.response.cache

data class CacheStatsResponse(
    val totalEntries: Long,
    val expiredEntries: Long,
    val entriesByProvider: Map<String, Long>,
    val cacheSize: Long,
    val additionalInfo: Map<String, String> = emptyMap()
)