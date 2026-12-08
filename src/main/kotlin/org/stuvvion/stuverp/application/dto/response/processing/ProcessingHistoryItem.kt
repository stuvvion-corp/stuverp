package org.stuvvion.stuverp.application.dto.response.processing

import org.stuvvion.stuverp.core.enums.type.FileType
import java.time.Instant

data class ProcessingHistoryItem(
    val id: String,
    val fileType: FileType,
    val documentType: String,
    val fileName: String,
    val confidence: Double,
    val processingTime: Long,
    val status: String,
    val createdAt: Instant = Instant.now()
)