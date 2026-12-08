package org.stuvvion.stuverp.core.model.invoice

import java.util.UUID

data class Waybill(
    val id: UUID = UUID.randomUUID(),
    val driverId: String,
    val destination: String,
    val plateNumber: String,
    val items: List<WaybillItem> = emptyList()
)