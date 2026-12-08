package org.stuvvion.stuverp.core.port.input.banking

import org.stuvvion.stuverp.core.model.banking.BankAccount
import java.util.UUID

interface ManageBankAccountUseCase {
    suspend fun createAccount(account: BankAccount): BankAccount
    suspend fun listAccounts(tenantId: UUID): List<BankAccount>
}