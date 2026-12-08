package org.stuvvion.stuverp.application.mapper.operations

import org.stuvvion.stuverp.core.enums.status.PurchaseOrderStatus
import org.stuvvion.stuverp.core.model.procurement.PurchaseOrder
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.PurchaseOrderEntity

object PurchaseOrderMapper {

    fun PurchaseOrderEntity.toDomain(): PurchaseOrder = PurchaseOrder(
        id = id,
        tenantId = tenantId,
        vendorId = vendorId,
        sourceQuoteId = sourceQuoteId,
        totalAmount = totalAmount,
        status = PurchaseOrderStatus.valueOf(status),
        createdAt = createdAt,
        version = version
    )

    fun PurchaseOrder.toEntity(): PurchaseOrderEntity = PurchaseOrderEntity(
        id = id,
        tenantId = tenantId,
        vendorId = vendorId,
        sourceQuoteId = sourceQuoteId,
        totalAmount = totalAmount,
        status = status.name,
        createdAt = createdAt,
        version = version
    )
}