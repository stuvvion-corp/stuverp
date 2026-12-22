package org.stuvvion.stuverp.core.service.accounting

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.accounting.Budget
import org.stuvvion.stuverp.core.port.input.accounting.ManageBudgetUseCase
import org.stuvvion.stuverp.core.port.output.accounting.BudgetRepositoryPort
import java.util.*

@Service("accountingBudgetService") // core.service.budget.BudgetService ya usa el nombre por defecto
class BudgetService(
    private val budgetRepo: BudgetRepositoryPort
) : ManageBudgetUseCase {

    override suspend fun createBudget(budget: Budget): Budget {
        return budgetRepo.save(budget)
    }

    override suspend fun getBudgetsByPeriod(tenantId: UUID, period: String): List<Budget> {
        return budgetRepo.findByPeriod(tenantId, period)
    }
}
