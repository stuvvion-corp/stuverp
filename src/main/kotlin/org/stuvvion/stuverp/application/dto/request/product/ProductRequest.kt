package org.stuvvion.stuverp.application.dto.request.product

data class ProductRequest(
    val description: String,
    val category: String? = null
)