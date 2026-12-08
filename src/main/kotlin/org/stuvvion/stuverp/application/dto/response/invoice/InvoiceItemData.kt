package org.stuvvion.stuverp.application.dto.response.invoice

import org.stuvvion.stuverp.core.enums.type.ItemType

data class InvoiceItemData(
    val id: String,
    val code: String,
    val productId: String,
    val description: String,
    val quantity: String,
    val unitPrice: String,
    val discount: String = "0",
    val tax: String? = "0.0",
    val taxAmount: String? = "0.0",
    val subtotal: String? = "0.0",
    val total: String = "0.0",
    val unitOfMeasure: String? = null,
    val itemType: ItemType? = null
)
