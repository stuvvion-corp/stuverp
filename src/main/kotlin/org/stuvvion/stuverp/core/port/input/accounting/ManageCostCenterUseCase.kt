package org.stuvvion.stuverp.core.port.input.accounting

import org.stuvvion.stuverp.core.model.accounting.CostCenter
import java.util.UUID

interface ManageCostCenterUseCase {
    suspend fun createCostCenter(costCenter: CostCenter): CostCenter
    suspend fun getCostCenter(id: UUID, tenantId: UUID): CostCenter?
    suspend fun listCostCenters(tenantId: UUID, activeOnly: Boolean = false): List<CostCenter>
    suspend fun updateCostCenter(costCenter: CostCenter): CostCenter
    suspend fun deactivateCostCenter(id: UUID, tenantId: UUID): CostCenter
}