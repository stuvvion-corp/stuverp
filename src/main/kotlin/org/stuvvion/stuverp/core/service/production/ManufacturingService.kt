package org.stuvvion.stuverp.core.service.production

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.stuvvion.stuverp.core.enums.status.ProductionStatus
import org.stuvvion.stuverp.core.model.production.Bom
import org.stuvvion.stuverp.core.model.production.ProductionOrder
import org.stuvvion.stuverp.core.port.input.operations.ManageManufacturingUseCase
import org.stuvvion.stuverp.core.port.output.operations.BomRepositoryPort
import org.stuvvion.stuverp.core.port.output.operations.ProductionOrderRepositoryPort
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Service
class ManufacturingService(
    private val bomRepo: BomRepositoryPort,
    private val productionRepo: ProductionOrderRepositoryPort
) : ManageManufacturingUseCase {

    override suspend fun createBom(bom: Bom): Bom = bomRepo.save(bom)

    override suspend fun getBom(id: UUID, tenantId: UUID): Bom? = bomRepo.findById(id, tenantId)

    override suspend fun listBoms(tenantId: UUID): List<Bom> = bomRepo.findAll(tenantId)

    override suspend fun createOrder(bomId: UUID, quantity: BigDecimal, tenantId: UUID): ProductionOrder {
        val bom = bomRepo.findById(bomId, tenantId)
            ?: throw NoSuchElementException("BOM $bomId not found")
        return productionRepo.save(
            ProductionOrder(tenantId = tenantId, bomId = bom.id, quantityToProduce = quantity)
        )
    }

    @Transactional
    override suspend fun startOrder(orderId: UUID, tenantId: UUID): Boolean {
        val order = productionRepo.findById(orderId, tenantId) ?: return false
        if (order.status != ProductionStatus.DRAFT) {
            throw IllegalStateException("Only DRAFT orders can be started (current: ${order.status})")
        }
        try {
            productionRepo.save(order.copy(status = ProductionStatus.IN_PROGRESS, startDate = Instant.now()))
        } catch (e: org.springframework.dao.OptimisticLockingFailureException) {
            throw ConcurrentModificationException(
                "This production order was modified by another request. Please refresh and try again."
            )
        }
        return true
    }

    @Transactional
    override suspend fun completeOrder(orderId: UUID, tenantId: UUID): Boolean {
        val order = productionRepo.findById(orderId, tenantId) ?: return false
        if (order.status != ProductionStatus.IN_PROGRESS) {
            throw IllegalStateException("Only IN_PROGRESS orders can be completed (current: ${order.status})")
        }
        try {
            productionRepo.save(order.copy(status = ProductionStatus.COMPLETED, completionDate = Instant.now()))
        } catch (e: org.springframework.dao.OptimisticLockingFailureException) {
            throw ConcurrentModificationException(
                "This production order was modified by another request. Please refresh and try again."
            )
        }
        return true
    }

    override suspend fun listOrders(tenantId: UUID): List<ProductionOrder> = productionRepo.findAll(tenantId)
}