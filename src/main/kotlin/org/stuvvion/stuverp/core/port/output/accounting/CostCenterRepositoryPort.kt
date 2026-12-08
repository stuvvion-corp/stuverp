package org.stuvvion.stuverp.core.port.output.accounting

import org.stuvvion.stuverp.core.model.accounting.CostCenter
import java.util.UUID

interface CostCenterRepositoryPort {
    suspend fun save(costCenter: CostCenter): CostCenter
    suspend fun findById(id: UUID): CostCenter?
    suspend fun findAllByTenantId(tenantId: UUID, activeOnly: Boolean): List<CostCenter>
}