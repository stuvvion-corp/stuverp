package org.stuvvion.stuverp.application.dto.response.document.batch

import org.stuvvion.stuverp.application.dto.response.classification.ClassificationItem
import org.stuvvion.stuverp.application.dto.response.classification.ClassificationSummary

data class BatchClassificationResult(
    val items: List<ClassificationItem>,
    val summary: ClassificationSummary,
    val processingMetadata: BatchProcessingMetadata
)