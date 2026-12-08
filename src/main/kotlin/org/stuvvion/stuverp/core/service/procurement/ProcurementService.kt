package org.stuvvion.stuverp.core.service.procurement

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.stuvvion.stuverp.core.enums.status.PurchaseOrderStatus
import org.stuvvion.stuverp.core.model.procurement.PurchaseOrder
import org.stuvvion.stuverp.core.port.input.operations.ManageProcurementUseCase
import org.stuvvion.stuverp.core.port.output.operations.PurchaseOrderRepositoryPort
import org.stuvvion.stuverp.core.port.output.operations.VendorQuoteRepositoryPort
import java.util.UUID

@Service
class ProcurementService(
    private val purchaseRepo: PurchaseOrderRepositoryPort,
    private val quoteRepo: VendorQuoteRepositoryPort
) : ManageProcurementUseCase {

    override suspend fun createPOFromQuote(quoteId: UUID, tenantId: UUID): PurchaseOrder {
        val quote = quoteRepo.findById(quoteId, tenantId)
            ?: throw NoSuchElementException("Quote $quoteId not found")

        if (!quote.isSelected) {
            throw IllegalStateException("Cannot create a purchase order from a quote that hasn't been selected")
        }

        return purchaseRepo.save(
            PurchaseOrder(
                tenantId = tenantId,
                vendorId = quote.vendorId,
                sourceQuoteId = quote.id,
                totalAmount = quote.amount
            )
        )
    }

    @Transactional
    override suspend fun receivePO(poId: UUID, tenantId: UUID): Boolean {
        val po = purchaseRepo.findById(poId, tenantId) ?: return false
        if (po.status != PurchaseOrderStatus.DRAFT) {
            throw IllegalStateException("Only DRAFT purchase orders can be received (current: ${po.status})")
        }
        try {
            purchaseRepo.save(po.copy(status = PurchaseOrderStatus.RECEIVED))
        } catch (e: org.springframework.dao.OptimisticLockingFailureException) {
            throw ConcurrentModificationException(
                "This purchase order was modified by another request. Please refresh and try again."
            )
        }
        return true
    }
    override suspend fun listPurchaseOrders(tenantId: UUID): List<PurchaseOrder> = purchaseRepo.findAll(tenantId)
}