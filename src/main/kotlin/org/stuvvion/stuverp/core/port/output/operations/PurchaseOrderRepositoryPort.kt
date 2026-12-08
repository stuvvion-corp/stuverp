package org.stuvvion.stuverp.core.port.output.operations

import org.stuvvion.stuverp.core.model.procurement.PurchaseOrder
import java.util.UUID

interface PurchaseOrderRepositoryPort {
    suspend fun save(order: PurchaseOrder): PurchaseOrder
    suspend fun findById(id: UUID, tenantId: UUID): PurchaseOrder?
    suspend fun findAll(tenantId: UUID): List<PurchaseOrder>
}