package org.stuvvion.stuverp.core.model.product

import java.util.UUID

data class Product(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val code: String,
    val name: String,
    val price: Double,
    val category: String,
    val taxRate: Double,
    val isActive: Boolean = true
)