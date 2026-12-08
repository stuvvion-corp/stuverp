package org.stuvvion.stuverp.infrastructure.persistence.adapters

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.banking.BankAccount
import org.stuvvion.stuverp.core.model.banking.BankTransaction
import org.stuvvion.stuverp.core.port.output.banking.BankAccountRepositoryPort
import org.stuvvion.stuverp.core.port.output.banking.BankTransactionRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.entity.banking.BankAccountEntity
import org.stuvvion.stuverp.infrastructure.persistence.entity.banking.BankTransactionEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.banking.R2DBCBankAccountReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.banking.R2DBCBankAccountWriteRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.banking.R2DBCBankTransactionReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.banking.R2DBCBankTransactionWriteRepository
import java.util.*

@Component
class BankingPersistenceAdapter(
    private val bankRead: R2DBCBankAccountReadRepository,
    private val bankWrite: R2DBCBankAccountWriteRepository,
    private val txRead: R2DBCBankTransactionReadRepository,
    private val txWrite: R2DBCBankTransactionWriteRepository
) : BankAccountRepositoryPort, BankTransactionRepositoryPort {

    override suspend fun save(account: BankAccount): BankAccount {
        val entity = BankAccountEntity(
            id = account.id,
            tenantId = account.tenantId,
            name = account.name,
            accountNumber = account.accountNumber,
            bankName = account.bankName,
            accountingCode = account.accountingCode,
            currency = account.currency
        )
        val saved = bankWrite.save(entity)
        return toDomain(saved)
    }

    override suspend fun findById(id: UUID): BankAccount? {
        return bankRead.findById(id)?.let { toDomain(it) }
    }

    override suspend fun findAll(tenantId: UUID): List<BankAccount> {
        return bankRead.findAllByTenantId(tenantId).map { toDomain(it) }
    }

    override suspend fun save(transaction: BankTransaction): BankTransaction {
        val entity = BankTransactionEntity(
            id = transaction.id,
            tenantId = transaction.tenantId,
            accountId = transaction.accountId,
            statementId = transaction.statementId,
            amount = transaction.amount,
            description = transaction.description,
            reference = transaction.reference,
            balance = transaction.balance,
            reconciledInvoiceId = transaction.reconciledInvoiceId,
            reconciledEntryId = transaction.reconciledEntryId,
            transactionDate = transaction.date
        )
        val saved = txWrite.save(entity)
        return toDomain(saved)
    }

    override suspend fun findByAccount(accountId: UUID, tenantId: UUID): List<BankTransaction> {
        return txRead.findAllByAccountIdAndTenantId(accountId, tenantId).map { toDomain(it) }
    }

    private fun toDomain(entity: BankAccountEntity): BankAccount = BankAccount(
        id = entity.id,
        tenantId = entity.tenantId,
        name = entity.name,
        accountNumber = entity.accountNumber,
        bankName = entity.bankName,
        accountingCode = entity.accountingCode,
        currency = entity.currency
    )

    private fun toDomain(entity: BankTransactionEntity): BankTransaction = BankTransaction(
        id = entity.id,
        tenantId = entity.tenantId,
        accountId = entity.accountId,
        statementId = entity.statementId,
        date = entity.transactionDate,
        description = entity.description,
        reference = entity.reference,
        amount = entity.amount,
        balance = entity.balance,
        reconciledInvoiceId = entity.reconciledInvoiceId,
        reconciledEntryId = entity.reconciledEntryId
    )
}