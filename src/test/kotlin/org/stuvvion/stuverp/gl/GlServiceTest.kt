package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.enums.type.AccountType
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.port.output.gl.GlRepositoryPort
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.gl.PostEntryCommand
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class InMemoryErpGrants : org.stuvvion.stuverp.core.port.output.erp.ErpRoleGrantPort {
    val rows = mutableListOf<org.stuvvion.stuverp.core.model.erp.ErpRoleGrant>()
    override suspend fun rolesOf(tenantId: UUID, userId: UUID) = rows.filter { it.tenantId == tenantId && it.userId == userId }.map { it.role }.toSet()
    override suspend fun list(tenantId: UUID) = rows.filter { it.tenantId == tenantId }
    override suspend fun grant(g: org.stuvvion.stuverp.core.model.erp.ErpRoleGrant) = if (rows.any { it.tenantId == g.tenantId && it.userId == g.userId && it.role == g.role }) false else { rows += g; true }
    override suspend fun revoke(tenantId: UUID, userId: UUID, role: org.stuvvion.stuverp.core.model.erp.ErpRole) = rows.removeIf { it.tenantId == tenantId && it.userId == userId && it.role == role }
}
fun erpAccess(principal: FakePrincipal, grants: InMemoryErpGrants, audit: InMemoryAudit) =
    org.stuvvion.stuverp.core.service.erp.ErpAccessService(principal, grants, audit, DirectUnitOfWork)

class InMemoryGl : GlRepositoryPort {
    val accs = mutableListOf<GlAccount>(); val entries = mutableListOf<JournalEntry>(); val periods = mutableMapOf<Triple<UUID, Int, Int>, PeriodStatus>()
    private var n = 0L
    override suspend fun accounts(tenantId: UUID, includeInactive: Boolean) = accs.filter { it.tenantId == tenantId && (includeInactive || it.active) }.sortedBy { it.code }
    override suspend fun accountByCode(tenantId: UUID, code: String) = accs.firstOrNull { it.tenantId == tenantId && it.code == code }
    override suspend fun accountsByIds(tenantId: UUID, ids: Collection<UUID>) = accs.filter { it.tenantId == tenantId && it.id in ids }
    override suspend fun insertAccount(a: GlAccount) = if (accs.any { it.tenantId == a.tenantId && it.code == a.code }) false else { accs += a; true }
    override suspend fun periodStatus(tenantId: UUID, year: Int, month: Int) = periods[Triple(tenantId, year, month)] ?: PeriodStatus.OPEN
    override suspend fun setPeriod(tenantId: UUID, year: Int, month: Int, status: PeriodStatus, userId: UUID) { periods[Triple(tenantId, year, month)] = status }
    override suspend fun nextEntryNumber(tenantId: UUID) = ++n
    override suspend fun insertEntry(e: JournalEntry) { entries += e }
    override suspend fun entry(tenantId: UUID, id: UUID) = entries.firstOrNull { it.tenantId == tenantId && it.id == id }
    override suspend fun entryBySource(tenantId: UUID, source: String, sourceRef: String) = entries.firstOrNull { it.tenantId == tenantId && it.source == source && it.sourceRef == sourceRef }
    override suspend fun entries(tenantId: UUID, from: LocalDate, to: LocalDate, limit: Int, offset: Int) =
        entries.filter { it.tenantId == tenantId && it.date in from..to }.sortedWith(compareBy({ it.date }, { it.number })).drop(offset).take(limit)
    override suspend fun lockTenant(tenantId: UUID) {}
    override suspend fun totals(tenantId: UUID, from: LocalDate?, to: LocalDate) =
        entries.filter { it.tenantId == tenantId && !it.date.isAfter(to) && (from == null || (!it.date.isBefore(from) && it.source != "YEARCLOSE" && entries.none { o -> o.id == it.reversalOf && o.source == "YEARCLOSE" })) }.flatMap { it.lines }.groupBy { it.accountId }
            .map { (id, ls) -> AccountTotals(id, ls.fold(BigDecimal.ZERO) { a, l -> a + l.debit }, ls.fold(BigDecimal.ZERO) { a, l -> a + l.credit }) }
    override suspend fun ledger(tenantId: UUID, accountId: UUID, from: LocalDate, to: LocalDate, limit: Int) =
        entries.filter { it.tenantId == tenantId && it.date in from..to }.flatMap { e -> e.lines.filter { it.accountId == accountId }.map { LedgerLine(e.id, e.number, e.date, e.description, it.debit, it.credit) } }
}

class GlServiceTest {
    private val tenant = UUID.randomUUID(); private val user = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(user, tenant, "OWNER"))
    private val repo = InMemoryGl(); private val audit = InMemoryAudit()
    private val clock = Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC)
    private val grants = InMemoryErpGrants()
    private val svc = GlService(erpAccess(principal, grants, audit), repo, audit, DirectUnitOfWork, clock)
    private val d = LocalDate.of(2026, 12, 10)
    private fun bd(s: String) = BigDecimal(s)

    private fun acc(code: String) = runBlocking { repo.accountByCode(tenant, code)!!.id }
    private fun line(code: String, debit: String = "0", credit: String = "0") = JournalLine(acc(code), bd(debit), bd(credit))
    private fun seeded() = runBlocking { svc.seedChart() }

    // ---- reglas puras ----
    @Test fun `un asiento descuadrado, de una linea o con importes invalidos se rechaza`() {
        val a = UUID.randomUUID(); val b = UUID.randomUUID()
        fun bad(vararg l: JournalLine) = assertThrows(GlValidationException::class.java) { GlRules.validateLines(l.toList()) }
        bad(JournalLine(a, bd("10"), bd("0")), JournalLine(b, bd("0"), bd("9.99")))
        bad(JournalLine(a, bd("10"), bd("0")))
        bad(JournalLine(a, bd("10"), bd("10")), JournalLine(b, bd("0"), bd("0")))
        bad(JournalLine(a, bd("-1"), bd("0")), JournalLine(b, bd("0"), bd("-1")))
        bad(JournalLine(a, bd("10.001"), bd("0")), JournalLine(b, bd("0"), bd("10.001")))
        GlRules.validateLines(listOf(JournalLine(a, bd("10.10"), bd("0")), JournalLine(b, bd("0"), bd("10.1"))))
    }

    @Test fun `el codigo de cuenta debe iniciar con el digito de su tipo`() {
        GlRules.validateCode("1.1.1.03", AccountType.ASSET)
        assertThrows(GlValidationException::class.java) { GlRules.validateCode("2.1", AccountType.ASSET) }
        assertThrows(GlValidationException::class.java) { GlRules.validateCode("1..1", AccountType.ASSET) }
        assertThrows(GlValidationException::class.java) { GlRules.validateCode("6", AccountType.ASSET) }
    }

    @Test fun `el plan base tiene padres consistentes y solo las hojas son imputables`() {
        val byCode = ChartTemplate.entries.associateBy { it.code }
        ChartTemplate.entries.forEach { e ->
            e.parentCode?.let { assertTrue(byCode.containsKey(it), "padre de ${e.code}"); assertFalse(byCode[it]!!.postable, "padre ${it} no imputable") }
            assertEquals(e.type, byCode[e.parentCode ?: e.code]!!.type)
        }
        assertEquals(ChartTemplate.entries.size, ChartTemplate.entries.map { it.code }.toSet().size)
    }

    // ---- servicio ----
    @Test fun `solo OWNER opera la contabilidad`() {
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
        assertThrows(GlForbiddenException::class.java) { runBlocking { svc.seedChart() } }
        principal.principal = AuthenticatedPrincipal(user, tenant, null)
        assertThrows(GlForbiddenException::class.java) { runBlocking { svc.trialBalance(null, d) } }
    }

    @Test fun `sembrar el plan es idempotente`() = runBlocking {
        val n = svc.seedChart(); assertEquals(ChartTemplate.entries.size, n)
        assertEquals(0, svc.seedChart())
        assertEquals(n, svc.accounts().size)
    }

    @Test fun `venta con IVA produce un balance cuadrado y estados coherentes`() = runBlocking {
        seeded()
        svc.post(PostEntryCommand(d, "Factura 001", listOf(line("1.1.2.01", debit = "1150"), line("4.1", credit = "1000"), line("2.1.2.01", credit = "150"))))
        svc.post(PostEntryCommand(d, "Compra de insumos", listOf(line("5.2.6", debit = "300"), line("1.1.3.01", debit = "45"), line("2.1.1.01", credit = "345"))))
        val tb = svc.trialBalance(null, d)
        assertTrue(tb.balanced); assertEquals(bd("1495"), tb.totalDebit)
        val bs = svc.balanceSheet(d)
        assertEquals(bd("1195"), bs.assets); assertEquals(bd("495"), bs.liabilities); assertEquals(bd("0"), bs.equity); assertEquals(bd("700"), bs.currentResult)
        assertTrue(bs.balanced)
        val pl = svc.incomeStatement(LocalDate.of(2026, 12, 1), d)
        assertEquals(bd("1000"), pl.revenue); assertEquals(bd("300"), pl.expenses); assertEquals(bd("700"), pl.netIncome)
    }

    @Test fun `no se imputa a cuentas padre, inexistentes ni inactivas`() = runBlocking {
        seeded()
        assertThrows(GlValidationException::class.java) { runBlocking { svc.post(PostEntryCommand(d, "x", listOf(line("1.1", debit = "5"), line("4.1", credit = "5")))) } }
        assertThrows(GlValidationException::class.java) { runBlocking { svc.post(PostEntryCommand(d, "x", listOf(JournalLine(UUID.randomUUID(), bd("5"), bd("0")), line("4.1", credit = "5")))) } }
        val i = repo.accs.indexOfFirst { it.code == "4.3" }; repo.accs[i] = repo.accs[i].copy(active = false)
        assertThrows(GlValidationException::class.java) { runBlocking { svc.post(PostEntryCommand(d, "x", listOf(line("1.1.1.01", debit = "5"), line("4.3", credit = "5")))) } }
        Unit
    }

    @Test fun `un origen con la misma referencia devuelve el asiento existente sin duplicar`() = runBlocking {
        seeded()
        val cmd = PostEntryCommand(d, "Factura", listOf(line("1.1.1.01", debit = "10"), line("4.1", credit = "10")), "EINVOICE", "3010202601...")
        val a = svc.post(cmd); val b = svc.post(cmd)
        assertEquals(a.id, b.id); assertEquals(1, repo.entries.size)
    }

    @Test fun `periodo cerrado rechaza asientos y reabrir los permite`() = runBlocking {
        seeded()
        val cmd = PostEntryCommand(d, "x", listOf(line("1.1.1.01", debit = "10"), line("4.1", credit = "10")))
        svc.closePeriod(2026, 12)
        assertThrows(GlConflictException::class.java) { runBlocking { svc.post(cmd) } }
        svc.reopenPeriod(2026, 12); svc.post(cmd)
        assertEquals(1, repo.entries.size)
    }

    @Test fun `reverso anula el efecto, referencia al original y no se repite`() = runBlocking {
        seeded()
        val e = svc.post(PostEntryCommand(d, "Venta", listOf(line("1.1.1.01", debit = "10"), line("4.1", credit = "10"))))
        val r = svc.reverse(e.id, d, "error de captura")
        assertEquals(e.id, r.reversalOf); assertEquals("REVERSAL", r.source)
        assertEquals(bd("0"), svc.trialBalance(null, d).rows.sumOf { it.balance.abs() })
        assertEquals(r.id, svc.reverse(e.id, d, "otra vez").id) // idempotente: no genera un segundo reverso
        assertEquals(2, repo.entries.size)
        assertThrows(GlConflictException::class.java) { runBlocking { svc.reverse(r.id, d, "x") } }
        assertThrows(GlValidationException::class.java) { runBlocking { svc.reverse(e.id, d.minusDays(1), "x") } }
        Unit
    }

    @Test fun `el cierre anual traslada el resultado, conserva el estado del periodo y se puede repetir y revertir`() = runBlocking {
        seeded()
        val day = LocalDate.of(2025, 6, 1); val start = LocalDate.of(2025, 1, 1); val end = LocalDate.of(2025, 12, 31)
        suspend fun add(debit: String, credit: String, v: String) = svc.post(PostEntryCommand(day, "x", listOf(line(debit, debit = v), line(credit, credit = v))))
        add("1.1.1.02", "4.1", "100"); add("5.1", "1.1.1.02", "30")
        val close = svc.closeYear(2025)
        assertEquals(0, svc.balanceSheet(end).currentResult.compareTo(BigDecimal.ZERO))
        assertEquals(0, svc.balanceSheet(end).equity.compareTo(bd("70"))); assertTrue(svc.balanceSheet(end).balanced)
        assertEquals(0, svc.incomeStatement(start, end).netIncome.compareTo(bd("70")))
        assertThrows(GlConflictException::class.java) { runBlocking { svc.closeYear(2025) } }
        add("1.1.1.02", "4.1", "5"); svc.closeYear(2025)
        assertEquals(0, svc.balanceSheet(end).equity.compareTo(bd("75")))
        svc.reverse(close.id, end, "reapertura")
        assertEquals(0, svc.incomeStatement(start, end).netIncome.compareTo(bd("75")))
        assertEquals(0, svc.balanceSheet(end).equity.compareTo(bd("5")))
        assertThrows(GlValidationException::class.java) { runBlocking { svc.closeYear(2026) } }
        assertThrows(GlValidationException::class.java) { runBlocking { svc.post(PostEntryCommand(day, "x", listOf(line("1.1.1.01", debit = "1"), line("4.1", credit = "1")), "YEARCLOSE")) } }
        Unit
    }

    @Test fun `aislamiento por tenant`() = runBlocking {
        seeded()
        val e = svc.post(PostEntryCommand(d, "Venta", listOf(line("1.1.1.01", debit = "10"), line("4.1", credit = "10"))))
        principal.principal = AuthenticatedPrincipal(user, UUID.randomUUID(), "OWNER")
        assertThrows(GlNotFoundException::class.java) { runBlocking { svc.entry(e.id) } }
        assertTrue(svc.accounts().isEmpty()); assertTrue(svc.trialBalance(null, d).rows.isEmpty())
    }

    @Test fun `crear cuenta valida padre, tipo y duplicados`() = runBlocking {
        seeded()
        val c = svc.createAccount("1.1.1.03", "Caja chica", AccountType.ASSET, true)
        assertEquals(4, c.level)
        assertThrows(GlConflictException::class.java) { runBlocking { svc.createAccount("1.1.1.03", "dup", AccountType.ASSET, true) } }
        assertThrows(GlValidationException::class.java) { runBlocking { svc.createAccount("1.1.1.01.1", "bajo hoja", AccountType.ASSET, true) } }
        assertThrows(GlValidationException::class.java) { runBlocking { svc.createAccount("1.9.1", "sin padre", AccountType.ASSET, true) } }
        assertTrue(audit.events.any { it.action == "GL_ACCOUNT_CREATED" })
    }

    @Test fun `cada operacion de escritura deja auditoria`() = runBlocking {
        seeded(); svc.post(PostEntryCommand(d, "v", listOf(line("1.1.1.01", debit = "1"), line("4.1", credit = "1"))))
        svc.closePeriod(2026, 11)
        assertEquals(setOf("GL_CHART_SEEDED", "GL_ENTRY_POSTED", "GL_PERIOD_CLOSED"), audit.events.map { it.action }.toSet())
    }
}
