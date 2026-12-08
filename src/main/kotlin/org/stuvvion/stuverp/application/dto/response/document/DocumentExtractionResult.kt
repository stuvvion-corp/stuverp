package org.stuvvion.stuverp.application.dto.response.document

import org.stuvvion.stuverp.core.enums.type.DocumentType

data class DocumentExtractionResult(
    val documentIndex: Int,
    val documentType: DocumentType,
    val success: Boolean,
    val confidence: Double,
    val rawText: String?,
    val extractedData: Map<String, Any?>,
    val processingTimeMs: Long
)