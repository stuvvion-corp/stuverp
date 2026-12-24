package org.stuvvion.stuverp.infrastructure.persistence.gl

import kotlinx.coroutines.reactor.awaitSingle
import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.enums.type.AccountType
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.port.output.gl.GlRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** Toda consulta filtra por tenant_id. Los asientos y líneas solo se insertan (inmutables). */
@Component
class R2dbcGlAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : GlRepositoryPort {

    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.str(c: String) = get(c, String::class.java)!!
    private fun Readable.dec(c: String) = get(c, BigDecimal::class.java)!!
    private fun Readable.date(c: String) = get(c, LocalDate::class.java)!!

    private fun toAccount(r: Readable) = GlAccount(r.uuid("id"), r.uuid("tenant_id"), r.str("code"), r.str("name"), AccountType.valueOf(r.str("type")),
        r.get("parent_id", UUID::class.java), (r.get("level", Integer::class.java)!!).toInt(), r.get("postable", java.lang.Boolean::class.java)!!.booleanValue(),
        r.get("active", java.lang.Boolean::class.java)!!.booleanValue())

    override suspend fun accounts(tenantId: UUID, includeInactive: Boolean) =
        db.sql("SELECT * FROM gl_accounts WHERE tenant_id = :t AND (:all OR active) ORDER BY code").bind("t", tenantId).bind("all", includeInactive)
            .map(::toAccount).flow().toList()

    override suspend fun accountByCode(tenantId: UUID, code: String) =
        db.sql("SELECT * FROM gl_accounts WHERE tenant_id = :t AND code = :c").bind("t", tenantId).bind("c", code).map(::toAccount).awaitOneOrNull()

    override suspend fun accountsByIds(tenantId: UUID, ids: Collection<UUID>): List<GlAccount> {
        if (ids.isEmpty()) return emptyList()
        return db.sql("SELECT * FROM gl_accounts WHERE tenant_id = :t AND id IN (:ids)").bind("t", tenantId).bind("ids", ids.toList())
            .map(::toAccount).flow().toList()
    }

    override suspend fun insertAccount(a: GlAccount): Boolean =
        db.sql("""INSERT INTO gl_accounts (id, tenant_id, code, name, type, parent_id, level, postable, active)
                  VALUES (:id, :t, :c, :n, :ty, :p, :l, :po, :ac) ON CONFLICT (tenant_id, code) DO NOTHING""")
            .bind("id", a.id).bind("t", a.tenantId).bind("c", a.code).bind("n", a.name).bind("ty", a.type.name)
            .let { if (a.parentId == null) it.bindNull("p", UUID::class.java) else it.bind("p", a.parentId) }
            .bind("l", a.level).bind("po", a.postable).bind("ac", a.active).fetch().awaitRowsUpdated() > 0

    override suspend fun periodStatus(tenantId: UUID, year: Int, month: Int) =
        db.sql("SELECT status FROM gl_periods WHERE tenant_id = :t AND year = :y AND month = :m").bind("t", tenantId).bind("y", year).bind("m", month)
            .map { r -> PeriodStatus.valueOf(r.str("status")) }.awaitOneOrNull() ?: PeriodStatus.OPEN

    override suspend fun setPeriod(tenantId: UUID, year: Int, month: Int, status: PeriodStatus, userId: UUID) {
        db.sql("""INSERT INTO gl_periods (tenant_id, year, month, status, changed_by) VALUES (:t, :y, :m, :s, :u)
                  ON CONFLICT (tenant_id, year, month) DO UPDATE SET status = :s, changed_by = :u, changed_at = NOW()""")
            .bind("t", tenantId).bind("y", year).bind("m", month).bind("s", status.name).bind("u", userId).fetch().awaitRowsUpdated()
    }

    override suspend fun nextEntryNumber(tenantId: UUID): Long =
        db.sql("""INSERT INTO gl_counters (tenant_id, last_number) VALUES (:t, 1)
                  ON CONFLICT (tenant_id) DO UPDATE SET last_number = gl_counters.last_number + 1 RETURNING last_number""")
            .bind("t", tenantId).map { r -> r.get("last_number", java.lang.Long::class.java)!!.toLong() }.awaitOneOrNull()!!

    override suspend fun insertEntry(e: JournalEntry) {
        db.sql("""INSERT INTO gl_journal_entries (id, tenant_id, number, entry_date, description, source, source_ref, reversal_of, created_by, created_at)
                  VALUES (:id, :t, :n, :d, :de, :s, :sr, :rv, :cb, :ca)""")
            .bind("id", e.id).bind("t", e.tenantId).bind("n", e.number).bind("d", e.date).bind("de", e.description).bind("s", e.source)
            .let { if (e.sourceRef == null) it.bindNull("sr", String::class.java) else it.bind("sr", e.sourceRef) }
            .let { if (e.reversalOf == null) it.bindNull("rv", UUID::class.java) else it.bind("rv", e.reversalOf) }
            .bind("cb", e.createdBy).bind("ca", OffsetDateTime.ofInstant(e.createdAt, java.time.ZoneOffset.UTC)).fetch().awaitRowsUpdated()
        e.lines.forEachIndexed { i, l ->
            db.sql("""INSERT INTO gl_journal_lines (id, tenant_id, entry_id, line_no, account_id, debit, credit, description, cost_center_id)
                      VALUES (:id, :t, :e, :n, :a, :d, :c, :de, :cc)""")
                .bind("id", UUID.randomUUID()).bind("t", e.tenantId).bind("e", e.id).bind("n", i + 1).bind("a", l.accountId).bind("d", l.debit).bind("c", l.credit)
                .let { if (l.description == null) it.bindNull("de", String::class.java) else it.bind("de", l.description) }
                .let { if (l.costCenterId == null) it.bindNull("cc", UUID::class.java) else it.bind("cc", l.costCenterId) }
                .fetch().awaitRowsUpdated()
        }
    }

    private suspend fun lines(tenantId: UUID, entryId: UUID) =
        db.sql("SELECT * FROM gl_journal_lines WHERE tenant_id = :t AND entry_id = :e ORDER BY line_no").bind("t", tenantId).bind("e", entryId)
            .map { r -> JournalLine(r.uuid("account_id"), r.dec("debit"), r.dec("credit"), r.get("description", String::class.java), r.get("cost_center_id", UUID::class.java)) }
            .flow().toList()

    private fun header(r: Readable, tenantId: UUID) = JournalEntry(r.uuid("id"), tenantId, r.get("number", java.lang.Long::class.java)!!.toLong(), r.date("entry_date"),
        r.str("description"), r.str("source"), r.get("source_ref", String::class.java), r.get("reversal_of", UUID::class.java), r.uuid("created_by"),
        r.get("created_at", OffsetDateTime::class.java)!!.toInstant(), emptyList())

    override suspend fun entry(tenantId: UUID, id: UUID) =
        db.sql("SELECT * FROM gl_journal_entries WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id)
            .map { r -> header(r, tenantId) }.awaitOneOrNull()?.let { it.copy(lines = lines(tenantId, it.id)) }

    override suspend fun entryBySource(tenantId: UUID, source: String, sourceRef: String) =
        db.sql("SELECT * FROM gl_journal_entries WHERE tenant_id = :t AND source = :s AND source_ref = :r").bind("t", tenantId).bind("s", source).bind("r", sourceRef)
            .map { r -> header(r, tenantId) }.awaitOneOrNull()?.let { it.copy(lines = lines(tenantId, it.id)) }

    override suspend fun entries(tenantId: UUID, from: LocalDate, to: LocalDate, limit: Int, offset: Int) =
        db.sql("""SELECT * FROM gl_journal_entries WHERE tenant_id = :t AND entry_date BETWEEN :f AND :to
                  ORDER BY entry_date, number LIMIT :l OFFSET :o""").bind("t", tenantId).bind("f", from).bind("to", to).bind("l", limit).bind("o", offset)
            .map { r -> header(r, tenantId) }.flow().toList().map { it.copy(lines = lines(tenantId, it.id)) }

    override suspend fun lockTenant(tenantId: UUID) {
        db.sql("SELECT pg_advisory_xact_lock(hashtext(:k))").bind("k", "gl-close:$tenantId").fetch().rowsUpdated().awaitSingle()
    }

    override suspend fun totals(tenantId: UUID, from: LocalDate?, to: LocalDate): List<AccountTotals> {
        val q = db.sql("""SELECT l.account_id, SUM(l.debit) AS d, SUM(l.credit) AS c FROM gl_journal_lines l
                          JOIN gl_journal_entries e ON e.id = l.entry_id
                          WHERE l.tenant_id = :t AND e.tenant_id = :t AND e.entry_date <= :to AND (CAST(:f AS DATE) IS NULL OR e.entry_date >= CAST(:f AS DATE))
                          AND (CAST(:f AS DATE) IS NULL OR (e.source <> 'YEARCLOSE' AND NOT EXISTS
                               (SELECT 1 FROM gl_journal_entries o WHERE o.id = e.reversal_of AND o.source = 'YEARCLOSE')))
                          GROUP BY l.account_id""").bind("t", tenantId).bind("to", to)
            .let { if (from == null) it.bindNull("f", LocalDate::class.java) else it.bind("f", from) }
        return q.map { r -> AccountTotals(r.uuid("account_id"), r.dec("d"), r.dec("c")) }.flow().toList()
    }

    override suspend fun ledger(tenantId: UUID, accountId: UUID, from: LocalDate, to: LocalDate, limit: Int) =
        db.sql("""SELECT e.id, e.number, e.entry_date, e.description, l.debit, l.credit FROM gl_journal_lines l JOIN gl_journal_entries e ON e.id = l.entry_id
                  WHERE l.tenant_id = :t AND e.tenant_id = :t AND l.account_id = :a AND e.entry_date BETWEEN :f AND :to ORDER BY e.entry_date, e.number, l.line_no LIMIT :l""")
            .bind("t", tenantId).bind("a", accountId).bind("f", from).bind("to", to).bind("l", limit)
            .map { r -> LedgerLine(r.uuid("id"), r.get("number", java.lang.Long::class.java)!!.toLong(), r.date("entry_date"), r.str("description"), r.dec("debit"), r.dec("credit")) }
            .flow().toList()
}
