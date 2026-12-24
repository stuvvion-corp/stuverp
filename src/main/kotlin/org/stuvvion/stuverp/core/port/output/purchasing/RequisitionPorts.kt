package org.stuvvion.stuverp.core.port.output.purchasing

import org.stuvvion.stuverp.core.model.purchasing.Requisition
import org.stuvvion.stuverp.core.model.purchasing.SupplierQuote
import java.util.UUID

interface RequisitionRepositoryPort {
    suspend fun nextNumber(tenantId: UUID): Long
    /** ¿Todos los ítems son de la organización y están activos? (la clave foránea no lo garantiza). */
    suspend fun itemsExist(tenantId: UUID, itemIds: Set<UUID>): Boolean
    suspend fun insert(r: Requisition)
    suspend fun find(tenantId: UUID, id: UUID, lock: Boolean): Requisition?
    suspend fun list(tenantId: UUID): List<Requisition>
    /** Persiste estado, decisor, orden y justificación. */
    suspend fun update(r: Requisition)
    /** false si el proveedor ya cotizó esa requisición. */
    suspend fun insertQuote(tenantId: UUID, q: SupplierQuote): Boolean
    suspend fun quotes(tenantId: UUID, requisitionId: UUID): List<SupplierQuote>
}
