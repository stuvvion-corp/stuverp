package org.stuvvion.stuverp.core.port.output.banking

import org.stuvvion.stuverp.core.model.banking.BankTransaction
import java.util.UUID

interface BankTransactionRepositoryPort {
    suspend fun save(transaction: BankTransaction): BankTransaction
    suspend fun findByAccount(accountId: UUID, tenantId: UUID): List<BankTransaction>
}