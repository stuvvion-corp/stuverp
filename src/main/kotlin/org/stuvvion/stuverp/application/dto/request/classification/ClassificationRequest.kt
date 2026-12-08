package org.stuvvion.stuverp.application.dto.request.classification

data class ClassificationRequest(
    val text: String,
    val context: Map<String, String> = emptyMap(),
    val categories: List<String>? = null,
    val language: String = "es"
)