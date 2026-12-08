package org.stuvvion.stuverp.core.ai.model

data class ProductClassificationResult(
    val category: String,
    val accountCode: String,
    val taxCategory: String,
    val confidence: Double
)