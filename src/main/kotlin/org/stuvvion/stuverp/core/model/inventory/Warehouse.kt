package org.stuvvion.stuverp.core.model.inventory

import java.util.UUID

data class Warehouse(
    val id: UUID = UUID.randomUUID(),

    val name: String,
    val location: String,
    val qrCode: String? = null
)
