package org.stuvvion.stuverp.application.dto.response.classification

data class ClassificationInput(
    val text: String,
    val context: Map<String, String> = emptyMap(),
    val categories: List<String>? = null,
    val language: String = "es"
)
