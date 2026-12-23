package org.stuvvion.stuverp.core.port.output.manufacturing

import org.stuvvion.stuverp.core.model.manufacturing.*
import java.math.BigDecimal
import java.util.UUID

interface ManufacturingRepositoryPort {
    suspend fun insertBom(b: MfgBom): Boolean
    suspend fun bom(tenantId: UUID, id: UUID): MfgBom?
    suspend fun boms(tenantId: UUID): List<MfgBom>
    suspend fun setBomActive(tenantId: UUID, id: UUID, active: Boolean): Boolean

    suspend fun nextNumber(tenantId: UUID): Long
    suspend fun insertOrder(o: MfgOrder)
    /** Con [lock] bloquea la orden hasta el fin de la transacción: serializa reportes simultáneos. */
    suspend fun order(tenantId: UUID, id: UUID, lock: Boolean): MfgOrder?
    suspend fun orders(tenantId: UUID, status: MfgStatus?): List<MfgOrder>
    suspend fun setStatus(tenantId: UUID, id: UUID, status: MfgStatus)
    suspend fun addProduced(tenantId: UUID, id: UUID, qty: BigDecimal, consumed: Map<UUID, BigDecimal>)

    suspend fun report(tenantId: UUID, orderId: UUID, ref: String): MfgReport?
    suspend fun insertReport(r: MfgReport)
    suspend fun reports(tenantId: UUID, orderId: UUID): List<MfgReport>
}
