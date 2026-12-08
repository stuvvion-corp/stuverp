package org.stuvvion.stuverp.infrastructure.persistence.entity.accounting

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Table("ledger_entries")
data class LedgerEntryEntity(
    @Id val id: UUID,
    val tenantId: UUID,
    val journalId: UUID,
    val accountId: UUID,
    val costCenterId: UUID?,
    val debit: BigDecimal,
    val credit: BigDecimal,
    val description: String?,
    val reference: String?,
    val createdAt: Instant = Instant.now()
)