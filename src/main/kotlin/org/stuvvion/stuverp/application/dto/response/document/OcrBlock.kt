package org.stuvvion.stuverp.application.dto.response.document

data class OcrBlock(
    val text: String,
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double
)