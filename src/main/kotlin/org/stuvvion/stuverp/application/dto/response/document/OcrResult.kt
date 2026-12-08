package org.stuvvion.stuverp.application.dto.response.document

data class OcrResult(
    val extractedText: String,
    val confidence: Double,
    val pages: List<OcrPage>
)