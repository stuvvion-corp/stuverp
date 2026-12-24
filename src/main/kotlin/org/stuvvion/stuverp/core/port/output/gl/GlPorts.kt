package org.stuvvion.stuverp.core.port.output.gl

import org.stuvvion.stuverp.core.model.gl.*
import java.time.LocalDate
import java.util.UUID

interface GlRepositoryPort {
    suspend fun accounts(tenantId: UUID, includeInactive: Boolean): List<GlAccount>
    suspend fun accountByCode(tenantId: UUID, code: String): GlAccount?
    suspend fun accountsByIds(tenantId: UUID, ids: Collection<UUID>): List<GlAccount>
    /** Inserta si no existe el código; devuelve false si ya existía. */
    suspend fun insertAccount(a: GlAccount): Boolean

    suspend fun periodStatus(tenantId: UUID, year: Int, month: Int): PeriodStatus
    suspend fun setPeriod(tenantId: UUID, year: Int, month: Int, status: PeriodStatus, userId: UUID)

    /** Siguiente número correlativo por tenant (sin huecos dentro de la transacción que lo consume). */
    suspend fun nextEntryNumber(tenantId: UUID): Long
    suspend fun insertEntry(e: JournalEntry)
    suspend fun entry(tenantId: UUID, id: UUID): JournalEntry?
    suspend fun entryBySource(tenantId: UUID, source: String, sourceRef: String): JournalEntry?
    suspend fun entries(tenantId: UUID, from: LocalDate, to: LocalDate, limit: Int, offset: Int): List<JournalEntry>

    /** Serializa, hasta el fin de la transacción, las operaciones que leen saldos y luego asientan (cierre anual). */
    suspend fun lockTenant(tenantId: UUID)

    /**
     * Totales por cuenta con fecha entre [from] (inclusive, null = desde el inicio) y [to] (inclusive).
     * Con [from] son movimientos del período y excluyen los cierres anuales (y sus reversos); sin él, saldos.
     */
    suspend fun totals(tenantId: UUID, from: LocalDate?, to: LocalDate): List<AccountTotals>
    suspend fun ledger(tenantId: UUID, accountId: UUID, from: LocalDate, to: LocalDate, limit: Int): List<LedgerLine>
}
