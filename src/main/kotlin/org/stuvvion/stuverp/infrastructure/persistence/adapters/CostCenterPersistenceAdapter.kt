package org.stuvvion.stuverp.infrastructure.persistence.adapters

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.accounting.CostCenter
import org.stuvvion.stuverp.core.port.output.accounting.CostCenterRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.entity.accounting.CostCenterEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.accounting.R2DBCCostCenterReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.accounting.R2DBCCostCenterWriteRepository
import java.util.UUID

@Component
class CostCenterPersistenceAdapter(
    private val readRepo: R2DBCCostCenterReadRepository,
    private val writeRepo: R2DBCCostCenterWriteRepository
) : CostCenterRepositoryPort {

    override suspend fun save(costCenter: CostCenter): CostCenter {
        val entity = CostCenterEntity(
            id = costCenter.id,
            tenantId = costCenter.tenantId,
            name = costCenter.name,
            code = costCenter.code,
            isActive = costCenter.isActive,
            parentId = costCenter.parentId
        )
        val saved = writeRepo.save(entity)
        return toDomain(saved)
    }

    override suspend fun findById(id: UUID): CostCenter? {
        return readRepo.findById(id)?.let { toDomain(it) }
    }

    override suspend fun findAllByTenantId(tenantId: UUID, activeOnly: Boolean): List<CostCenter> {
        return readRepo.findAllByTenantId(tenantId, activeOnly).map { toDomain(it) }
    }

    private fun toDomain(entity: CostCenterEntity): CostCenter = CostCenter(
        id = entity.id,
        tenantId = entity.tenantId,
        code = entity.code,
        name = entity.name,
        isActive = entity.isActive,
        parentId = entity.parentId
    )
}