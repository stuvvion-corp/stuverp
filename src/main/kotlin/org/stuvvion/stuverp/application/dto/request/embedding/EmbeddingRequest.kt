package org.stuvvion.stuverp.application.dto.request.embedding

data class EmbeddingRequest(
    val model: String,
    val input: String
)