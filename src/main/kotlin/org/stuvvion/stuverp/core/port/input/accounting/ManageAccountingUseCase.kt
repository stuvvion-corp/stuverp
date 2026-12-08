package org.stuvvion.stuverp.core.port.input.accounting

import org.stuvvion.stuverp.core.model.accounting.AccountingPattern
import java.util.UUID

interface ManageAccountingUseCase {
    suspend fun createPattern(pattern: AccountingPattern): AccountingPattern
    suspend fun listPatterns(tenantId: UUID): List<AccountingPattern>
    suspend fun getPattern(id: UUID, tenantId: UUID): AccountingPattern?
}