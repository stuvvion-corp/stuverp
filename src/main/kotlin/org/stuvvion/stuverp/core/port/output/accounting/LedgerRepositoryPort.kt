package org.stuvvion.stuverp.core.port.output.accounting

import org.stuvvion.stuverp.core.model.accounting.LedgerEntry
import java.util.UUID

interface LedgerRepositoryPort {
    suspend fun save(entry: LedgerEntry): LedgerEntry
    suspend fun findAll(tenantId: UUID): List<LedgerEntry>
}
