package org.stuvvion.stuverp.core.port.output.inventory

import org.stuvvion.stuverp.core.model.inventory.*
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

interface LotRepositoryPort {
    /** Crea o devuelve el lote y lo bloquea hasta el fin de la transacción. No cambia el vencimiento de uno existente. */
    suspend fun lockOrCreate(tenantId: UUID, itemId: UUID, code: String, expiry: LocalDate?): Lot
    /** Existencia del lote sumando todas las bodegas. */
    suspend fun onHand(tenantId: UUID, lotId: UUID): BigDecimal
    /** Saldos mayores a cero del ítem. */
    suspend fun balances(tenantId: UUID, itemId: UUID, warehouseId: UUID?): List<LotBalance>
    /** Suma [delta] al saldo del lote en la bodega y anota la línea del movimiento. */
    suspend fun apply(tenantId: UUID, movementId: UUID, lotId: UUID, warehouseId: UUID, delta: BigDecimal)
    suspend fun movementLots(tenantId: UUID, movementId: UUID): List<LotQuantity>
    suspend fun expiring(tenantId: UUID, until: LocalDate): List<LotBalance>
    suspend fun trace(tenantId: UUID, lotId: UUID): List<LotTrace>
    suspend fun setTracking(tenantId: UUID, itemId: UUID, tracking: Tracking)
    suspend fun find(tenantId: UUID, itemId: UUID, code: String): Lot?
    /** Un lote bloqueado no se vende ni consume. */
    suspend fun setBlocked(tenantId: UUID, lotId: UUID, blocked: Boolean)

    /** Sin trazabilidad (pruebas unitarias que no la usan): ningún ítem puede tener lotes. */
    object None : LotRepositoryPort {
        private fun no(): Nothing = error("trazabilidad no configurada")
        override suspend fun lockOrCreate(tenantId: UUID, itemId: UUID, code: String, expiry: LocalDate?) = no()
        override suspend fun onHand(tenantId: UUID, lotId: UUID) = no()
        override suspend fun balances(tenantId: UUID, itemId: UUID, warehouseId: UUID?) = no()
        override suspend fun apply(tenantId: UUID, movementId: UUID, lotId: UUID, warehouseId: UUID, delta: BigDecimal) = no()
        override suspend fun movementLots(tenantId: UUID, movementId: UUID): List<LotQuantity> = emptyList()
        override suspend fun expiring(tenantId: UUID, until: LocalDate) = no()
        override suspend fun trace(tenantId: UUID, lotId: UUID) = no()
        override suspend fun setTracking(tenantId: UUID, itemId: UUID, tracking: Tracking) = no()
        override suspend fun find(tenantId: UUID, itemId: UUID, code: String) = no()
        override suspend fun setBlocked(tenantId: UUID, lotId: UUID, blocked: Boolean) = no()
    }
}
