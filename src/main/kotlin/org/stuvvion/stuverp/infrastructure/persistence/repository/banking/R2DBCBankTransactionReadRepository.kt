package org.stuvvion.stuverp.infrastructure.persistence.repository.banking

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.banking.BankTransactionEntity
import java.util.UUID

interface R2DBCBankTransactionReadRepository : CoroutineCrudRepository<BankTransactionEntity, UUID> {
    suspend fun findAllByAccountIdAndTenantId(accountId: UUID, tenantId: UUID): List<BankTransactionEntity>
}