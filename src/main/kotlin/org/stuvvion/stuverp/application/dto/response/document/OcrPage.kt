package org.stuvvion.stuverp.application.dto.response.document

data class OcrPage(
    val pageNumber: Int,
    val text: String,
    val confidence: Double,
    val width: Double? = null,
    val height: Double? = null,
    val blocks: List<OcrBlock> = emptyList()
)