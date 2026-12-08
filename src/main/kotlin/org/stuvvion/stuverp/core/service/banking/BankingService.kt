package org.stuvvion.stuverp.core.service.banking

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.banking.BankAccount
import org.stuvvion.stuverp.core.model.banking.BankTransaction
import org.stuvvion.stuverp.core.port.input.banking.ManageBankAccountUseCase
import org.stuvvion.stuverp.core.port.input.banking.ReconcileBankUseCase
import org.stuvvion.stuverp.core.port.output.banking.BankAccountRepositoryPort
import org.stuvvion.stuverp.core.port.output.banking.BankTransactionRepositoryPort
import java.util.*

@Service
class BankingService(
    private val bankRepo: BankAccountRepositoryPort,
    private val txRepo: BankTransactionRepositoryPort
) : ManageBankAccountUseCase, ReconcileBankUseCase {

    override suspend fun createAccount(account: BankAccount): BankAccount {
        return bankRepo.save(account)
    }

    override suspend fun listAccounts(tenantId: UUID): List<BankAccount> {
        return bankRepo.findAll(tenantId)
    }

    override suspend fun reconcile(accountId: UUID, transactionId: UUID): Boolean {
        // Implementation for bank reconciliation
        return true
    }

    override suspend fun getTransactions(accountId: UUID, tenantId: UUID): List<BankTransaction> {
        return txRepo.findByAccount(accountId, tenantId)
    }
}