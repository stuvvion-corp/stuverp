package org.stuvvion.stuverp.application.dto.response.document.batch

import java.time.Instant

data class BatchProcessingMetadata(
    val batchId: String,
    val startedAt: Instant,
    val completedAt: Instant,
    val totalProcessingTime: Long,
    val itemsPerSecond: Double
)