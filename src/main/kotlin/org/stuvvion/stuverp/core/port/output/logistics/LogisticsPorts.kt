package org.stuvvion.stuverp.core.port.output.logistics

import org.stuvvion.stuverp.core.model.logistics.Carrier
import org.stuvvion.stuverp.core.model.logistics.PendingDelivery
import org.stuvvion.stuverp.core.model.logistics.Shipment
import java.util.UUID

interface LogisticsRepositoryPort {
    /** false si la identificación ya existe. */
    suspend fun insertCarrier(c: Carrier): Boolean
    suspend fun carriers(tenantId: UUID): List<Carrier>
    suspend fun carrier(tenantId: UUID, id: UUID): Carrier?
    suspend fun pendingDeliveries(tenantId: UUID): List<PendingDelivery>
    suspend fun deliveryExists(tenantId: UUID, deliveryId: UUID): Boolean
    suspend fun nextNumber(tenantId: UUID): Long
    /** false si alguna entrega ya va en un envío activo; en ese caso se debe revertir la transacción. */
    suspend fun insert(s: Shipment): Boolean
    suspend fun find(tenantId: UUID, id: UUID): Shipment?
    suspend fun list(tenantId: UUID): List<Shipment>
    /** Guarda el estado; [release] devuelve las entregas a pendientes. */
    suspend fun update(s: Shipment, release: Boolean)
}
