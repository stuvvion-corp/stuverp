package org.stuvvion.stuverp.core.port.output.purchasing

import org.stuvvion.stuverp.core.model.purchasing.PurchaseAtsData
import java.util.UUID

interface AtsDataPort {
    suspend fun save(tenantId: UUID, billId: UUID, data: PurchaseAtsData)
    suspend fun find(tenantId: UUID, billIds: Collection<UUID>): Map<UUID, PurchaseAtsData>
}
