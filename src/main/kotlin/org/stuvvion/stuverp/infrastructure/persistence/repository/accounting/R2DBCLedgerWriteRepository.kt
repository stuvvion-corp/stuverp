package org.stuvvion.stuverp.infrastructure.persistence.repository.accounting

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.accounting.LedgerEntryEntity
import java.util.UUID

interface R2DBCLedgerWriteRepository : CoroutineCrudRepository<LedgerEntryEntity, UUID>