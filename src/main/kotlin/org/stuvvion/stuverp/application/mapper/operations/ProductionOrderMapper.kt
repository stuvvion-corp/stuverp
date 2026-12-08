package org.stuvvion.stuverp.application.mapper.operations

import org.stuvvion.stuverp.core.enums.status.ProductionStatus
import org.stuvvion.stuverp.core.model.production.ProductionOrder
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.ProductionOrderEntity

object ProductionOrderMapper {

    fun ProductionOrderEntity.toDomain(): ProductionOrder = ProductionOrder(
        id = id,
        tenantId = tenantId,
        bomId = bomId,
        quantityToProduce = quantityToProduce,
        status = ProductionStatus.valueOf(status),
        startDate = startDate,
        completionDate = completionDate,
        version = version
    )

    fun ProductionOrder.toEntity(): ProductionOrderEntity = ProductionOrderEntity(
        id = id,
        tenantId = tenantId,
        bomId = bomId,
        quantityToProduce = quantityToProduce,
        status = status.name,
        startDate = startDate,
        completionDate = completionDate,
        version = version
    )
}