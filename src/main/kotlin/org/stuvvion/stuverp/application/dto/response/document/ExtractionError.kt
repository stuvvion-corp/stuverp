package org.stuvvion.stuverp.application.dto.response.document

import org.stuvvion.stuverp.core.enums.type.DocumentType

data class ExtractionError(
    val documentIndex: Int,
    val documentType: DocumentType,
    val error: String
)
