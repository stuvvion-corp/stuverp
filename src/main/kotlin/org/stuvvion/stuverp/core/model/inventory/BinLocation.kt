package org.stuvvion.stuverp.core.model.inventory

import java.util.*

data class BinLocation(
    val id: UUID = UUID.randomUUID(),
    val warehouseId: UUID,
    val code: String,
    val qrCode: String? = null
)
