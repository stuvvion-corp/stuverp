package org.stuvvion.stuverp.application.dto.response.document.batch

data class ProcessingSummary(
    val totalFiles: Int,
    val processed: Int,
    val failed: Int,
    val averageConfidence: Double
)