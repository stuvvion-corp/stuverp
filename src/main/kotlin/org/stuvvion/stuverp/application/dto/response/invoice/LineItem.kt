package org.stuvvion.stuverp.application.dto.response.invoice

data class LineItem(
    val description: String,
    val quantity: Double,
    val unitPrice: Double,
    val totalPrice: Double,
    val taxRate: Double? = null
)
