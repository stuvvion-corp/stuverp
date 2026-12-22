package org.stuvvion.stuverp.core.port.output.inventory

import org.stuvvion.stuverp.core.model.inventory.*
import java.time.LocalDate
import java.util.UUID

interface InventoryRepositoryPort {
    suspend fun insertWarehouse(w: InvWarehouse): Boolean
    suspend fun warehouses(tenantId: UUID): List<InvWarehouse>
    suspend fun warehouse(tenantId: UUID, id: UUID): InvWarehouse?
    suspend fun insertItem(i: InvItem): Boolean
    suspend fun items(tenantId: UUID, includeInactive: Boolean): List<InvItem>
    suspend fun item(tenantId: UUID, id: UUID): InvItem?

    /** Devuelve la fila de stock (creándola en cero si no existe) BLOQUEADA hasta el fin de la transacción: serializa movimientos concurrentes. */
    suspend fun lockStock(tenantId: UUID, itemId: UUID, warehouseId: UUID): StockRow
    suspend fun saveStock(tenantId: UUID, row: StockRow)
    suspend fun stock(tenantId: UUID, itemId: UUID?, warehouseId: UUID?): List<StockRow>

    suspend fun nextMovementNumber(tenantId: UUID): Long
    suspend fun insertMovement(m: InvMovement)
    suspend fun movementBySource(tenantId: UUID, source: String, sourceRef: String): InvMovement?
    suspend fun kardex(tenantId: UUID, itemId: UUID, warehouseId: UUID?, from: LocalDate, to: LocalDate, limit: Int): List<InvMovement>
}
