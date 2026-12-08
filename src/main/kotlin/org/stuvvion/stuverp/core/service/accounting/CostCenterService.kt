package org.stuvvion.stuverp.core.service.accounting

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.accounting.CostCenter
import org.stuvvion.stuverp.core.port.input.accounting.ManageCostCenterUseCase
import org.stuvvion.stuverp.core.port.output.accounting.CostCenterRepositoryPort
import java.util.UUID

@Service
class CostCenterService(
    private val costCenterRepo: CostCenterRepositoryPort
) : ManageCostCenterUseCase {

    private companion object {
        const val MAX_HIERARCHY_DEPTH = 50
    }

    override suspend fun createCostCenter(costCenter: CostCenter): CostCenter {
        validateParent(costCenterId = costCenter.id, parentId = costCenter.parentId, tenantId = costCenter.tenantId)
        return costCenterRepo.save(costCenter)
    }

    override suspend fun getCostCenter(id: UUID, tenantId: UUID): CostCenter? {
        val costCenter = costCenterRepo.findById(id) ?: return null
        return if (costCenter.tenantId == tenantId) costCenter else null
    }

    override suspend fun listCostCenters(tenantId: UUID, activeOnly: Boolean): List<CostCenter> {
        return costCenterRepo.findAllByTenantId(tenantId, activeOnly)
    }

    override suspend fun updateCostCenter(costCenter: CostCenter): CostCenter {
        validateParent(costCenterId = costCenter.id, parentId = costCenter.parentId, tenantId = costCenter.tenantId)
        return costCenterRepo.save(costCenter)
    }

    override suspend fun deactivateCostCenter(id: UUID, tenantId: UUID): CostCenter {
        val existing = getCostCenter(id, tenantId)
            ?: throw IllegalArgumentException("Cost center not found for tenant: $id")
        return costCenterRepo.save(existing.copy(isActive = false))
    }

    private suspend fun validateParent(costCenterId: UUID, parentId: UUID?, tenantId: UUID) {
        if (parentId == null) return

        var currentId: UUID? = parentId
        var depth = 0

        while (currentId != null) {
            if (depth > MAX_HIERARCHY_DEPTH) {
                throw IllegalStateException(
                    "Cost center hierarchy exceeds maximum depth of $MAX_HIERARCHY_DEPTH; possible corrupted data"
                )
            }

            val current = costCenterRepo.findById(currentId)
                ?: throw IllegalArgumentException("Parent cost center not found: $currentId")

            require(current.tenantId == tenantId) {
                "Parent cost center belongs to a different tenant"
            }

            if (current.id == costCenterId) {
                throw IllegalArgumentException(
                    "Cannot set parent: this would create a cycle in the cost center hierarchy"
                )
            }

            currentId = current.parentId
            depth++
        }
    }
}