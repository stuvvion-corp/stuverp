package org.stuvvion.stuverp.infrastructure.persistence.repository.banking

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.banking.BankAccountEntity
import java.util.UUID

interface R2DBCBankAccountWriteRepository : CoroutineCrudRepository<BankAccountEntity, UUID>