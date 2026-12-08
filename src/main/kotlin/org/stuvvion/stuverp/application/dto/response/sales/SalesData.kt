package org.stuvvion.stuverp.application.dto.response.sales

data class SalesData(
    val date: String,
    val amount: Double,
    val product: String,
    val quantity: Int,
    val category: String
)