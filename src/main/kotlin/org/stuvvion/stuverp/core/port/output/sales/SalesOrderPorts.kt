package org.stuvvion.stuverp.core.port.output.sales

import org.stuvvion.stuverp.core.model.sales.*
import java.math.BigDecimal
import java.util.UUID

interface SalesOrderRepositoryPort {
    suspend fun nextNumber(tenantId: UUID): Long
    suspend fun insert(o: SalesOrder)
    /** [lock] = FOR UPDATE: serializa entregas, facturación y cambios de estado del pedido. */
    suspend fun order(tenantId: UUID, id: UUID, lock: Boolean): SalesOrder?
    suspend fun orders(tenantId: UUID, status: SoStatus?): List<SalesOrder>
    suspend fun setStatus(tenantId: UUID, id: UUID, status: SoStatus)
    suspend fun setInvoice(tenantId: UUID, id: UUID, invoiceId: UUID)
    suspend fun addDelivered(orderId: UUID, lineNo: Int, qty: BigDecimal)
    /** false si esa referencia de entrega ya se procesó. */
    suspend fun registerDelivery(tenantId: UUID, orderId: UUID, ref: String): Boolean
    /** Cantidad pendiente de entregar por ítem en pedidos confirmados, sin contar [exceptOrder]. */
    suspend fun committed(tenantId: UUID, exceptOrder: UUID): Map<UUID, BigDecimal>
}
