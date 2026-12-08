package org.stuvvion.stuverp.core.port.input.banking

import org.stuvvion.stuverp.core.model.banking.BankTransaction
import java.util.UUID

interface ReconcileBankUseCase {
    suspend fun reconcile(accountId: UUID, transactionId: UUID): Boolean
    suspend fun getTransactions(accountId: UUID, tenantId: UUID): List<BankTransaction>
}