package org.stuvvion.stuverp.application.dto.response.embedding

data class EmbeddingData(
    val embedding: List<Double>,
    val index: Int
)