package org.stuvvion.stuverp.infrastructure.persistence.adapters

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.application.mapper.operations.PurchaseOrderMapper.toDomain
import org.stuvvion.stuverp.application.mapper.operations.PurchaseOrderMapper.toEntity
import org.stuvvion.stuverp.core.model.procurement.PurchaseOrder
import org.stuvvion.stuverp.core.port.output.operations.PurchaseOrderRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.repository.operations.R2DBCPurchaseReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.operations.R2DBCPurchaseWriteRepository
import java.util.UUID

@Component
class ProcurementPersistenceAdapter(
    private val readRepo: R2DBCPurchaseReadRepository,
    private val writeRepo: R2DBCPurchaseWriteRepository
) : PurchaseOrderRepositoryPort {

    override suspend fun save(order: PurchaseOrder): PurchaseOrder =
        writeRepo.save(order.toEntity()).toDomain()

    override suspend fun findById(id: UUID, tenantId: UUID): PurchaseOrder? =
        readRepo.findByIdAndTenantId(id, tenantId)?.toDomain()

    override suspend fun findAll(tenantId: UUID): List<PurchaseOrder> =
        readRepo.findAllByTenantId(tenantId).map { it.toDomain() }.toList()
}