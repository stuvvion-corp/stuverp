package org.stuvvion.stuverp.application.dto.response.document

data class BulkExtractionResult(
    val successful: List<DocumentExtractionResult>,
    val failed: List<ExtractionError>,
    val summary: ExtractionSummary
)
