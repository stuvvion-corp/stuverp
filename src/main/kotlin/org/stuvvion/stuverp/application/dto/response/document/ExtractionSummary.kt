package org.stuvvion.stuverp.application.dto.response.document

data class ExtractionSummary(
    val totalDocuments: Int,
    val extracted: Int,
    val failed: Int,
    val totalFields: Int
)
