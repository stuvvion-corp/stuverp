package org.stuvvion.stuverp.application.dto.response.trade

data class CustomsItem(
    val itemNumber: Int,
    val productDescription: String,
    val tariffCode: String,
    val quantity: Double,
    val unit: String,
    val unitValue: Double,
    val totalValue: Double,
    val weight: Double,
    val originCountry: String,
    val preferenceCriteria: String? = null
)