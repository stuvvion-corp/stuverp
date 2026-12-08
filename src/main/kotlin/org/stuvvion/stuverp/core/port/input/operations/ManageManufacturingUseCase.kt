package org.stuvvion.stuverp.core.port.input.operations

import org.stuvvion.stuverp.core.model.production.Bom
import org.stuvvion.stuverp.core.model.production.ProductionOrder
import java.math.BigDecimal
import java.util.UUID

interface ManageManufacturingUseCase {
    suspend fun createBom(bom: Bom): Bom
    suspend fun getBom(id: UUID, tenantId: UUID): Bom?
    suspend fun listBoms(tenantId: UUID): List<Bom>
    suspend fun createOrder(bomId: UUID, quantity: BigDecimal, tenantId: UUID): ProductionOrder
    suspend fun startOrder(orderId: UUID, tenantId: UUID): Boolean
    suspend fun completeOrder(orderId: UUID, tenantId: UUID): Boolean
    suspend fun listOrders(tenantId: UUID): List<ProductionOrder>
}