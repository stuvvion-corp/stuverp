package org.stuvvion.stuverp.core.port.input.accounting

import org.stuvvion.stuverp.core.model.accounting.Budget
import java.util.UUID

interface ManageBudgetUseCase {
    suspend fun createBudget(budget: Budget): Budget
    suspend fun getBudgetsByPeriod(tenantId: UUID, period: String): List<Budget>
}