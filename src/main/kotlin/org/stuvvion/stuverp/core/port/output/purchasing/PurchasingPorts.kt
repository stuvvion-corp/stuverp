package org.stuvvion.stuverp.core.port.output.purchasing

import org.stuvvion.stuverp.core.model.purchasing.*
import java.math.BigDecimal
import java.util.UUID

interface PurchasingRepositoryPort {
    suspend fun insertSupplier(s: Supplier): Boolean
    suspend fun suppliers(tenantId: UUID): List<Supplier>
    suspend fun supplier(tenantId: UUID, id: UUID): Supplier?

    suspend fun nextOrderNumber(tenantId: UUID): Long
    suspend fun insertOrder(po: PurchaseOrder)
    /** [lock] = SELECT … FOR UPDATE (dentro de transacción): serializa recepciones, aprobaciones y facturación sobre la misma orden. */
    suspend fun order(tenantId: UUID, id: UUID, lock: Boolean): PurchaseOrder?
    suspend fun orders(tenantId: UUID, status: PoStatus?): List<PurchaseOrder>
    suspend fun setOrderStatus(tenantId: UUID, id: UUID, status: PoStatus, approvedBy: UUID?)
    suspend fun addReceived(orderId: UUID, lineNo: Int, qty: BigDecimal)
    suspend fun addBilled(orderId: UUID, subtotal: BigDecimal)
    /** false si esa referencia de recepción ya se procesó (reintento idempotente). */
    suspend fun registerReceipt(tenantId: UUID, orderId: UUID, ref: String): Boolean

    suspend fun insertBill(b: SupplierBill): Boolean
    suspend fun bill(tenantId: UUID, id: UUID, lock: Boolean): SupplierBill?
    suspend fun bills(tenantId: UUID, openOnly: Boolean): List<SupplierBill>
    /** Facturas de proveedor con fecha en el rango (sin tope): base de los reportes tributarios. */
    suspend fun billsBetween(tenantId: UUID, from: java.time.LocalDate, to: java.time.LocalDate): List<SupplierBill>
    suspend fun setBillPaid(tenantId: UUID, id: UUID, paid: BigDecimal)
    suspend fun insertPayment(p: SupplierPayment)
}
