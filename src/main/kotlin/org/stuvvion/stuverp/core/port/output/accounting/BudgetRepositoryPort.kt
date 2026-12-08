package org.stuvvion.stuverp.core.port.output.accounting

import org.stuvvion.stuverp.core.model.accounting.Budget
import java.util.UUID

interface BudgetRepositoryPort {
    suspend fun save(budget: Budget): Budget
    suspend fun findByPeriod(tenantId: UUID, period: String): List<Budget>
}
