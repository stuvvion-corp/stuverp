package org.stuvvion.stuverp.core.model.logistics

import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

enum class ShipmentStatus { PLANNED, DISPATCHED, DELIVERED, FAILED, CANCELLED }

data class Carrier(val id: UUID, val tenantId: UUID, val identification: String, val name: String)
/** Entrega de un pedido de venta que todavía no va en ningún envío. */
data class PendingDelivery(val id: UUID, val orderNumber: Long, val customer: String, val reference: String)
data class Shipment(
    val id: UUID, val tenantId: UUID, val number: Long, val carrierId: UUID, val plate: String?, val driver: String?, val destination: String,
    val plannedDate: LocalDate, val freightCost: BigDecimal, val status: ShipmentStatus, val deliveryIds: List<UUID>,
    val dispatchedDate: LocalDate?, val deliveredDate: LocalDate?, val receivedBy: String?, val note: String?,
)
