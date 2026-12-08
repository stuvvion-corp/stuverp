package org.stuvvion.stuverp.core.port.input.operations

import org.stuvvion.stuverp.core.model.procurement.PurchaseOrder
import java.util.UUID

interface ManageProcurementUseCase {
    suspend fun createPOFromQuote(quoteId: UUID, tenantId: UUID): PurchaseOrder
    suspend fun receivePO(poId: UUID, tenantId: UUID): Boolean
    suspend fun listPurchaseOrders(tenantId: UUID): List<PurchaseOrder>
}