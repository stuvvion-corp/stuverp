package org.stuvvion.stuverp.core.port.output.budget

import org.stuvvion.stuverp.core.model.budget.*
import java.util.UUID

interface BudgetRepositoryPort {
    suspend fun insert(b: Budget): Boolean
    suspend fun budget(tenantId: UUID, id: UUID, lock: Boolean): Budget?
    suspend fun budgets(tenantId: UUID, year: Int?): List<Budget>
    suspend fun replaceLines(budgetId: UUID, lines: List<BudgetLine>)
    suspend fun lines(budgetId: UUID): List<BudgetLine>
    suspend fun approve(tenantId: UUID, id: UUID, approvedBy: UUID)
}
