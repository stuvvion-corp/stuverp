package org.stuvvion.stuverp.infrastructure.persistence.adapters

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.application.mapper.operations.ProductionOrderMapper.toEntity
import org.stuvvion.stuverp.application.mapper.operations.ProductionOrderMapper.toDomain
import org.stuvvion.stuverp.core.model.production.ProductionOrder
import org.stuvvion.stuverp.core.port.output.operations.ProductionOrderRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.repository.operations.R2DBCProductionReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.operations.R2DBCProductionWriteRepository
import java.util.UUID

@Component
class ProductionOrderPersistenceAdapter(
    private val productionReadRepo: R2DBCProductionReadRepository,
    private val productionWriteRepo: R2DBCProductionWriteRepository
) : ProductionOrderRepositoryPort {

    override suspend fun save(order: ProductionOrder): ProductionOrder =
        productionWriteRepo.save(order.toEntity()).toDomain()

    override suspend fun findById(id: UUID, tenantId: UUID): ProductionOrder? =
        productionReadRepo.findByIdAndTenantId(id, tenantId)?.toDomain()

    override suspend fun findAll(tenantId: UUID): List<ProductionOrder> =
        productionReadRepo.findAllByTenantId(tenantId).map { it.toDomain() }.toList()
}