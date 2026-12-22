package org.stuvvion.stuverp.infrastructure.persistence.bank

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.bank.*
import org.stuvvion.stuverp.core.port.output.bank.BankRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id. Las partidas del libro se leen de gl_* (solo lectura). */
@Component
class R2dbcBankAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : BankRepositoryPort {

    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.str(c: String) = get(c, String::class.java)!!
    private fun Readable.dec(c: String) = get(c, BigDecimal::class.java)!!
    private fun Readable.date(c: String) = get(c, LocalDate::class.java)!!

    private fun toAccount(r: Readable) = BankAccount(r.uuid("id"), r.uuid("tenant_id"), r.str("name"), r.str("bank_name"), r.str("number_last4"), r.str("currency").trim(),
        r.uuid("gl_account_id"), r.dec("opening_balance"), r.date("opening_date"), r.get("active", java.lang.Boolean::class.java)!!.booleanValue())
    private fun toLine(r: Readable) = StatementLine(r.uuid("id"), r.uuid("tenant_id"), r.uuid("bank_account_id"), r.date("line_date"), r.str("description"),
        r.get("reference", String::class.java), r.dec("amount"), r.str("external_id"), StatementStatus.valueOf(r.str("status")), r.get("matched_gl_line_id", UUID::class.java),
        r.get("note", String::class.java))
    private fun toBook(r: Readable) = BookLine(r.uuid("gl_line_id"), r.uuid("entry_id"), r.get("number", java.lang.Long::class.java)!!.toLong(), r.date("entry_date"),
        r.str("description"), r.dec("amount"))

    override suspend fun insertAccount(a: BankAccount) {
        db.sql("""INSERT INTO bank_accounts (id, tenant_id, name, bank_name, number_last4, currency, gl_account_id, opening_balance, opening_date, active)
                  VALUES (:id, :t, :n, :b, :l, :c, :g, :o, :od, :a)""")
            .bind("id", a.id).bind("t", a.tenantId).bind("n", a.name).bind("b", a.bankName).bind("l", a.numberLast4).bind("c", a.currency)
            .bind("g", a.glAccountId).bind("o", a.openingBalance).bind("od", a.openingDate).bind("a", a.active).fetch().awaitRowsUpdated()
    }
    override suspend fun accounts(tenantId: UUID) =
        db.sql("SELECT * FROM bank_accounts WHERE tenant_id = :t ORDER BY name").bind("t", tenantId).map(::toAccount).flow().toList()
    override suspend fun account(tenantId: UUID, id: UUID) =
        db.sql("SELECT * FROM bank_accounts WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toAccount).awaitOneOrNull()
    override suspend fun accountByGl(tenantId: UUID, glAccountId: UUID) =
        db.sql("SELECT * FROM bank_accounts WHERE tenant_id = :t AND gl_account_id = :g").bind("t", tenantId).bind("g", glAccountId).map(::toAccount).awaitOneOrNull()

    override suspend fun insertLines(lines: List<StatementLine>): Int {
        var n = 0
        for (l in lines) {
            n += db.sql("""INSERT INTO bank_statement_lines (id, tenant_id, bank_account_id, line_date, description, reference, amount, external_id, status)
                           VALUES (:id, :t, :b, :d, :de, :r, :a, :e, 'UNMATCHED') ON CONFLICT (tenant_id, bank_account_id, external_id) DO NOTHING""")
                .bind("id", l.id).bind("t", l.tenantId).bind("b", l.bankAccountId).bind("d", l.date).bind("de", l.description)
                .let { if (l.reference == null) it.bindNull("r", String::class.java) else it.bind("r", l.reference) }
                .bind("a", l.amount).bind("e", l.externalId).fetch().awaitRowsUpdated().toInt()
        }
        return n
    }
    override suspend fun line(tenantId: UUID, id: UUID) =
        db.sql("SELECT * FROM bank_statement_lines WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toLine).awaitOneOrNull()

    override suspend fun lines(tenantId: UUID, bankAccountId: UUID, status: StatementStatus?, limit: Int, offset: Int) =
        db.sql("""SELECT * FROM bank_statement_lines WHERE tenant_id = :t AND bank_account_id = :b AND (CAST(:s AS VARCHAR) IS NULL OR status = :s)
                  ORDER BY line_date, created_at, id LIMIT :l OFFSET :o""").bind("t", tenantId).bind("b", bankAccountId)
            .let { if (status == null) it.bindNull("s", String::class.java) else it.bind("s", status.name) }
            .bind("l", limit).bind("o", offset).map(::toLine).flow().toList()

    /** Pendientes a la fecha: sin conciliar, o conciliadas con una partida del libro posterior a la fecha de corte. */
    override suspend fun unmatchedLines(tenantId: UUID, bankAccountId: UUID, upTo: LocalDate) =
        db.sql("""SELECT s.* FROM bank_statement_lines s
                  LEFT JOIN gl_journal_lines l ON l.id = s.matched_gl_line_id
                  LEFT JOIN gl_journal_entries e ON e.id = l.entry_id
                  WHERE s.tenant_id = :t AND s.bank_account_id = :b AND s.line_date <= :u AND s.status <> 'IGNORED'
                    AND (s.status = 'UNMATCHED' OR e.entry_date > :u) ORDER BY s.line_date, s.id""")
            .bind("t", tenantId).bind("b", bankAccountId).bind("u", upTo).map(::toLine).flow().toList()

    override suspend fun statementBalance(tenantId: UUID, bankAccountId: UUID, upTo: LocalDate) =
        db.sql("SELECT COALESCE(SUM(amount), 0) AS s FROM bank_statement_lines WHERE tenant_id = :t AND bank_account_id = :b AND line_date <= :u")
            .bind("t", tenantId).bind("b", bankAccountId).bind("u", upTo).map { r -> r.dec("s") }.awaitOneOrNull() ?: BigDecimal.ZERO

    override suspend fun match(tenantId: UUID, lineId: UUID, glLineId: UUID, userId: UUID): Boolean = try {
        db.sql("""UPDATE bank_statement_lines SET status = 'MATCHED', matched_gl_line_id = :g, matched_by = :u, matched_at = NOW()
                  WHERE tenant_id = :t AND id = :id AND status = 'UNMATCHED'""")
            .bind("g", glLineId).bind("u", userId).bind("t", tenantId).bind("id", lineId).fetch().awaitRowsUpdated() == 1L
    } catch (e: org.springframework.dao.DataIntegrityViolationException) { false } // partida ya usada (índice único)

    override suspend fun unmatch(tenantId: UUID, lineId: UUID) =
        db.sql("""UPDATE bank_statement_lines SET status = 'UNMATCHED', matched_gl_line_id = NULL, matched_by = NULL, matched_at = NULL
                  WHERE tenant_id = :t AND id = :id AND status = 'MATCHED'""").bind("t", tenantId).bind("id", lineId).fetch().awaitRowsUpdated() == 1L

    override suspend fun ignore(tenantId: UUID, lineId: UUID, note: String, userId: UUID) =
        db.sql("""UPDATE bank_statement_lines SET status = 'IGNORED', note = :n, matched_by = :u, matched_at = NOW()
                  WHERE tenant_id = :t AND id = :id AND status = 'UNMATCHED'""").bind("n", note).bind("u", userId).bind("t", tenantId).bind("id", lineId).fetch().awaitRowsUpdated() == 1L

    private val bookSelect = """SELECT l.id AS gl_line_id, e.id AS entry_id, e.number, e.entry_date, COALESCE(l.description, e.description) AS description, (l.debit - l.credit) AS amount, l.account_id AS account_id_x
                                FROM gl_journal_lines l JOIN gl_journal_entries e ON e.id = l.entry_id"""

    override suspend fun unmatchedBook(tenantId: UUID, glAccountId: UUID, after: LocalDate, upTo: LocalDate) =
        db.sql("""$bookSelect LEFT JOIN bank_statement_lines s ON s.matched_gl_line_id = l.id
                  WHERE l.tenant_id = :t AND e.tenant_id = :t AND l.account_id = :g AND e.entry_date > :af AND e.entry_date <= :u AND (s.id IS NULL OR s.line_date > :u)
                  ORDER BY e.entry_date, e.number, l.line_no""").bind("t", tenantId).bind("g", glAccountId).bind("af", after).bind("u", upTo).map(::toBook).flow().toList()

    override suspend fun bookLine(tenantId: UUID, glLineId: UUID) =
        db.sql("$bookSelect WHERE l.tenant_id = :t AND e.tenant_id = :t AND l.id = :id").bind("t", tenantId).bind("id", glLineId)
            .map { r -> r.uuid("account_id_x") to toBook(r) }.awaitOneOrNull()

    override suspend fun bookLineOfEntry(tenantId: UUID, entryId: UUID, glAccountId: UUID) =
        db.sql("$bookSelect WHERE l.tenant_id = :t AND e.tenant_id = :t AND e.id = :e AND l.account_id = :g").bind("t", tenantId).bind("e", entryId).bind("g", glAccountId)
            .map(::toBook).awaitOneOrNull()

    override suspend fun bookBalance(tenantId: UUID, glAccountId: UUID, upTo: LocalDate) =
        db.sql("""SELECT COALESCE(SUM(l.debit - l.credit), 0) AS s FROM gl_journal_lines l JOIN gl_journal_entries e ON e.id = l.entry_id
                  WHERE l.tenant_id = :t AND e.tenant_id = :t AND l.account_id = :g AND e.entry_date <= :u""")
            .bind("t", tenantId).bind("g", glAccountId).bind("u", upTo).map { r -> r.dec("s") }.awaitOneOrNull() ?: BigDecimal.ZERO
}
