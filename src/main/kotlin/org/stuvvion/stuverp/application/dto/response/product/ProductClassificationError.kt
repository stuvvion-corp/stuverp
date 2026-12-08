package org.stuvvion.stuverp.application.dto.response.product

data class ProductClassificationError(
    val productIndex: Int,
    val productName: String,
    val error: String
)