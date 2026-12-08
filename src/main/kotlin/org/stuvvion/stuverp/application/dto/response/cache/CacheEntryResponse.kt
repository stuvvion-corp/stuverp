package org.stuvvion.stuverp.application.dto.response.cache

import java.time.Instant

data class CacheEntryResponse(
    val key: String,
    val value: String,
    val type: String,
    val aiProvider: String,
    val operation: String,
    val confidence: Double?,
    val processingTime: Long,
    val expiresAt: Instant,
    val createdAt: Instant
)