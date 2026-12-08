package org.stuvvion.stuverp.core.port.output.operations

import org.stuvvion.stuverp.core.model.production.ProductionOrder
import java.util.UUID

interface ProductionOrderRepositoryPort {
    suspend fun save(order: ProductionOrder): ProductionOrder
    suspend fun findById(id: UUID, tenantId: UUID): ProductionOrder?
    suspend fun findAll(tenantId: UUID): List<ProductionOrder>
}