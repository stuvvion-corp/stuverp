package org.stuvvion.stuverp.core.model.inventory

import java.math.BigDecimal
import java.util.UUID

data class Product(
    val id: UUID = UUID.randomUUID(),

    val name: String,
    val sku: String,
    val barcode: String? = null,
    val qrCode: String? = null,
    val price: BigDecimal,
    val currentStock: BigDecimal = BigDecimal.ZERO
)
