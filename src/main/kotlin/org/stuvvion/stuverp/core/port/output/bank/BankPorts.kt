package org.stuvvion.stuverp.core.port.output.bank

import org.stuvvion.stuverp.core.model.bank.*
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

interface BankRepositoryPort {
    suspend fun insertAccount(a: BankAccount)
    suspend fun accounts(tenantId: UUID): List<BankAccount>
    suspend fun account(tenantId: UUID, id: UUID): BankAccount?
    suspend fun accountByGl(tenantId: UUID, glAccountId: UUID): BankAccount?

    /** Inserta las líneas nuevas (por external_id) y devuelve cuántas se insertaron. */
    suspend fun insertLines(lines: List<StatementLine>): Int
    suspend fun line(tenantId: UUID, id: UUID): StatementLine?
    suspend fun lines(tenantId: UUID, bankAccountId: UUID, status: StatementStatus?, limit: Int, offset: Int): List<StatementLine>
    suspend fun unmatchedLines(tenantId: UUID, bankAccountId: UUID, upTo: LocalDate): List<StatementLine>
    suspend fun statementBalance(tenantId: UUID, bankAccountId: UUID, upTo: LocalDate): BigDecimal

    /** Concilia atómicamente: falla (false) si la línea ya no está pendiente o la partida ya está usada. */
    suspend fun match(tenantId: UUID, lineId: UUID, glLineId: UUID, userId: UUID): Boolean
    suspend fun unmatch(tenantId: UUID, lineId: UUID): Boolean
    suspend fun ignore(tenantId: UUID, lineId: UUID, note: String, userId: UUID): Boolean

    /** Partidas del libro sobre la cuenta contable del banco aún no conciliadas, posteriores a [after] (apertura del banco) y hasta [upTo]. */
    suspend fun unmatchedBook(tenantId: UUID, glAccountId: UUID, after: LocalDate, upTo: LocalDate): List<BookLine>
    suspend fun bookLine(tenantId: UUID, glLineId: UUID): Pair<UUID, BookLine>? // (accountId, línea)
    suspend fun bookLineOfEntry(tenantId: UUID, entryId: UUID, glAccountId: UUID): BookLine?
    suspend fun bookBalance(tenantId: UUID, glAccountId: UUID, upTo: LocalDate): BigDecimal
}
