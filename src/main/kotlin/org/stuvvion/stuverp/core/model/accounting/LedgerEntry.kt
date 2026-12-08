package org.stuvvion.stuverp.core.model.accounting

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class LedgerEntry(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val journalId: UUID,
    val accountId: UUID,
    val costCenterId: UUID? = null,
    val debit: BigDecimal = BigDecimal.ZERO,
    val credit: BigDecimal = BigDecimal.ZERO,
    val description: String?,
    val reference: String?,
    val timestamp: Instant = Instant.now()
)