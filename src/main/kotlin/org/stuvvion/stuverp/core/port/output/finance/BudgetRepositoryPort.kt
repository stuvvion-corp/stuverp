package org.stuvvion.stuverp.core.port.output.finance

import org.stuvvion.stuverp.core.model.accounting.Budget

interface BudgetRepositoryPort {
    suspend fun save(budget: Budget): Budget
}