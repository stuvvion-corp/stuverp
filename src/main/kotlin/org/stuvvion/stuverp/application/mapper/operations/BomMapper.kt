package org.stuvvion.stuverp.application.mapper.operations

import org.stuvvion.stuverp.core.model.production.BOMComponent
import org.stuvvion.stuverp.core.model.production.BillOfMaterials
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.BomComponentEntity
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.BomEntity

object BomMapper {

    fun toDomain(entity: BomEntity, components: List<BomComponentEntity>): BillOfMaterials = BillOfMaterials(
        id = entity.id,
        tenantId = entity.tenantId,
        name = entity.name,
        finishedProductId = entity.finishedProductId,
        components = components.map {
            BOMComponent(
                rawProductId = it.rawProductId,
                quantity = it.quantity,
                unitOfMeasure = it.unitOfMeasure
            )
        },
        laborCostEstimate = entity.laborCostEstimate,
        overheadCostEstimate = entity.overheadCostEstimate
    )

    fun BillOfMaterials.toEntity(): BomEntity = BomEntity(
        id = this.id,
        tenantId = this.tenantId,
        finishedProductId = this.finishedProductId,
        name = this.name,
        laborCostEstimate = this.laborCostEstimate,
        overheadCostEstimate = this.overheadCostEstimate
    )

    fun BillOfMaterials.toComponentEntities(): List<BomComponentEntity> =
        this.components.map {
            BomComponentEntity(
                bomId = this.id,
                rawProductId = it.rawProductId,
                quantity = it.quantity,
                unitOfMeasure = it.unitOfMeasure
            )
        }
}