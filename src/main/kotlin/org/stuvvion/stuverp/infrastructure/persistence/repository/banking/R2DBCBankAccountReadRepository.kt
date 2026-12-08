package org.stuvvion.stuverp.infrastructure.persistence.repository.banking

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.banking.BankAccountEntity
import java.util.UUID

interface R2DBCBankAccountReadRepository : CoroutineCrudRepository<BankAccountEntity, UUID> {
    suspend fun findAllByTenantId(tenantId: UUID): List<BankAccountEntity>
}