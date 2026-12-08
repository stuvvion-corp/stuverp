package org.stuvvion.stuverp.core.port.output.banking

import org.stuvvion.stuverp.core.model.banking.BankAccount
import java.util.UUID

interface BankAccountRepositoryPort {
    suspend fun save(account: BankAccount): BankAccount
    suspend fun findById(id: UUID): BankAccount?
    suspend fun findAll(tenantId: UUID): List<BankAccount>
}