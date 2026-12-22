package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.bank.*
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.port.output.bank.BankRepositoryPort
import org.stuvvion.stuverp.core.service.bank.BankService
import org.stuvvion.stuverp.core.service.bank.ImportResult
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

class InMemoryBank(private val gl: InMemoryGl) : BankRepositoryPort {
    val accs = mutableListOf<BankAccount>(); val lines = mutableListOf<StatementLine>()
    override suspend fun insertAccount(a: BankAccount) { accs += a }
    override suspend fun accounts(tenantId: UUID) = accs.filter { it.tenantId == tenantId }
    override suspend fun account(tenantId: UUID, id: UUID) = accs.firstOrNull { it.tenantId == tenantId && it.id == id }
    override suspend fun accountByGl(tenantId: UUID, glAccountId: UUID) = accs.firstOrNull { it.tenantId == tenantId && it.glAccountId == glAccountId }
    override suspend fun insertLines(lines: List<StatementLine>): Int { var n = 0; for (l in lines) if (this.lines.none { it.tenantId == l.tenantId && it.bankAccountId == l.bankAccountId && it.externalId == l.externalId }) { this.lines += l; n++ }; return n }
    override suspend fun line(tenantId: UUID, id: UUID) = lines.firstOrNull { it.tenantId == tenantId && it.id == id }
    override suspend fun lines(tenantId: UUID, bankAccountId: UUID, status: StatementStatus?, limit: Int, offset: Int) =
        lines.filter { it.tenantId == tenantId && it.bankAccountId == bankAccountId && (status == null || it.status == status) }.sortedBy { it.date }.drop(offset).take(limit)
    private fun bookOf(t: UUID, glAccountId: UUID): List<Pair<UUID, BookLine>> = gl.entries.filter { it.tenantId == t }.flatMap { e ->
        e.lines.mapIndexedNotNull { i, l -> if (l.accountId == glAccountId) UUID.nameUUIDFromBytes("${e.id}-$i".toByteArray()) to BookLine(UUID.nameUUIDFromBytes("${e.id}-$i".toByteArray()), e.id, e.number, e.date, e.description, l.debit - l.credit) else null } }
    private fun bookDate(t: UUID, glLineId: UUID?) = gl.accs.filter { it.tenantId == t }.flatMap { bookOf(t, it.id) }.firstOrNull { it.first == glLineId }?.second?.date
    override suspend fun unmatchedLines(tenantId: UUID, bankAccountId: UUID, upTo: LocalDate) = lines.filter {
        it.tenantId == tenantId && it.bankAccountId == bankAccountId && !it.date.isAfter(upTo) && it.status != StatementStatus.IGNORED &&
            (it.status == StatementStatus.UNMATCHED || bookDate(tenantId, it.matchedGlLineId)!!.isAfter(upTo)) }
    override suspend fun statementBalance(tenantId: UUID, bankAccountId: UUID, upTo: LocalDate) = lines.filter { it.tenantId == tenantId && it.bankAccountId == bankAccountId && !it.date.isAfter(upTo) }.fold(BigDecimal.ZERO) { a, l -> a + l.amount }
    private fun set(id: UUID, f: (StatementLine) -> StatementLine) { val i = lines.indexOfFirst { it.id == id }; lines[i] = f(lines[i]) }
    override suspend fun match(tenantId: UUID, lineId: UUID, glLineId: UUID, userId: UUID): Boolean {
        val l = line(tenantId, lineId) ?: return false
        if (l.status != StatementStatus.UNMATCHED || lines.any { it.matchedGlLineId == glLineId }) return false
        set(lineId) { it.copy(status = StatementStatus.MATCHED, matchedGlLineId = glLineId) }; return true
    }
    override suspend fun unmatch(tenantId: UUID, lineId: UUID): Boolean { val l = line(tenantId, lineId) ?: return false; if (l.status != StatementStatus.MATCHED) return false; set(lineId) { it.copy(status = StatementStatus.UNMATCHED, matchedGlLineId = null) }; return true }
    override suspend fun ignore(tenantId: UUID, lineId: UUID, note: String, userId: UUID): Boolean { val l = line(tenantId, lineId) ?: return false; if (l.status != StatementStatus.UNMATCHED) return false; set(lineId) { it.copy(status = StatementStatus.IGNORED, note = note) }; return true }
    override suspend fun unmatchedBook(tenantId: UUID, glAccountId: UUID, after: LocalDate, upTo: LocalDate) = bookOf(tenantId, glAccountId).map { it.second }.filter {
        it.date.isAfter(after) && !it.date.isAfter(upTo) && lines.none { s -> s.matchedGlLineId == it.glLineId && !s.date.isAfter(upTo) } }
    override suspend fun bookLine(tenantId: UUID, glLineId: UUID) = gl.accs.filter { it.tenantId == tenantId }.firstNotNullOfOrNull { a -> bookOf(tenantId, a.id).firstOrNull { it.first == glLineId }?.let { a.id to it.second } }
    override suspend fun bookLineOfEntry(tenantId: UUID, entryId: UUID, glAccountId: UUID) = bookOf(tenantId, glAccountId).map { it.second }.firstOrNull { it.entryId == entryId }
    override suspend fun bookBalance(tenantId: UUID, glAccountId: UUID, upTo: LocalDate) = bookOf(tenantId, glAccountId).map { it.second }.filter { !it.date.isAfter(upTo) }.fold(BigDecimal.ZERO) { a, l -> a + l.amount }
}

class BankTest {
    private fun bd(s: String) = BigDecimal(s)
    private fun sl(d: String, amt: String, id: UUID = UUID.randomUUID()) = StatementLine(id, UUID.randomUUID(), UUID.randomUUID(), LocalDate.parse(d), "x", null, bd(amt), id.toString(), StatementStatus.UNMATCHED, null)
    private fun bl(d: String, amt: String) = BookLine(UUID.randomUUID(), UUID.randomUUID(), 1, LocalDate.parse(d), "x", bd(amt))

    // ---- CSV ----
    @Test fun `parsea csv con debito y credito, comillas y fechas dd-MM-yyyy`() {
        val l = BankRules.parseCsv("fecha,descripcion,referencia,debito,credito\n2026-12-01,\"Pago, proveedor\",R1,100.50,\n05/12/2026,Deposito,R2,,300.00\n")
        assertEquals(2, l.size); assertEquals(bd("-100.50"), l[0].amount); assertEquals("Pago, proveedor", l[0].description)
        assertEquals(bd("300.00"), l[1].amount); assertEquals(LocalDate.of(2026, 12, 5), l[1].date)
    }
    @Test fun `csv invalido se rechaza con mensaje de linea`() {
        listOf("a,b\n1,2", "fecha,descripcion,monto\nno-fecha,x,5", "fecha,descripcion,monto\n2026-12-01,x,abc", "fecha,descripcion,monto\n2026-12-01,x,0", "fecha,descripcion,monto\n2026-12-01,x,1.234", "fecha,descripcion,monto\n")
            .forEach { assertThrows(GlValidationException::class.java, { BankRules.parseCsv(it) }, it) }
    }
    @Test fun `lineas identicas en un archivo son movimientos distintos pero reimportar no duplica`() {
        val csv = "fecha,descripcion,monto\n2026-12-01,Comision,-1.00\n2026-12-01,Comision,-1.00\n"
        val a = BankRules.parseCsv(csv); val b = BankRules.parseCsv(csv)
        assertEquals(2, a.map { it.externalId }.toSet().size); assertEquals(a.map { it.externalId }, b.map { it.externalId })
    }

    // ---- conciliación automática ----
    @Test fun `concilia importe igual y fecha cercana, elige la mas cercana y no reutiliza`() {
        val b1 = bl("2026-12-01", "100.00"); val b2 = bl("2026-12-03", "100.00")
        val m = BankRules.autoMatch(listOf(sl("2026-12-03", "100.00")), listOf(b1, b2), 5)
        assertEquals(1, m.size); assertEquals(b2.glLineId, m[0].second.glLineId)
        assertTrue(BankRules.autoMatch(listOf(sl("2026-12-20", "100.00")), listOf(b1), 5).isEmpty())   // fuera de tolerancia
        assertTrue(BankRules.autoMatch(listOf(sl("2026-12-01", "99.99")), listOf(b1), 5).isEmpty())    // otro importe
        assertTrue(BankRules.autoMatch(listOf(sl("2026-12-01", "-100.00")), listOf(b1), 5).isEmpty())  // signo opuesto
    }
    @Test fun `la ambiguedad no se concilia sola`() {
        assertTrue(BankRules.autoMatch(listOf(sl("2026-12-02", "10")), listOf(bl("2026-12-01", "10"), bl("2026-12-03", "10")), 5).isEmpty()) // dos partidas igual de cercanas
        assertTrue(BankRules.autoMatch(listOf(sl("2026-12-02", "10"), sl("2026-12-02", "10")), listOf(bl("2026-12-02", "10")), 5).isEmpty()) // dos extractos compiten por una partida
    }

    // ---- servicio ----
    private val tenant = UUID.randomUUID(); private val user = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(user, tenant, "OWNER"))
    private val glRepo = InMemoryGl(); private val audit = InMemoryAudit()
    private val access = erpAccess(principal, InMemoryErpGrants(), audit)
    private val gl = GlService(access, glRepo, audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val repo = InMemoryBank(glRepo)
    private val bank = BankService(access, repo, glRepo, gl, audit, DirectUnitOfWork)
    private fun glId(code: String) = runBlocking { glRepo.accountByCode(tenant, code)!!.id }
    private suspend fun setup(): BankAccount { gl.seedChart(); return bank.createAccount("Operativa", "Banco Pichincha", "2200123456", "USD", "1.1.1.02", bd("1000.00"), LocalDate.of(2026, 11, 30)) }
    private suspend fun entry(d: String, debitCode: String, creditCode: String, amt: String) =
        gl.post(PostEntryCommand(LocalDate.parse(d), "mov", listOf(JournalLine(glId(debitCode), bd(amt), bd("0")), JournalLine(glId(creditCode), bd("0"), bd(amt)))))

    @Test fun `crea cuenta bancaria guardando solo los ultimos 4 digitos y validando la cuenta contable`() = runBlocking {
        val a = setup(); assertEquals("3456", a.numberLast4)
        assertThrows(GlConflictException::class.java) { runBlocking { bank.createAccount("Otra", "B", "123456", "USD", "1.1.1.02", bd("0"), LocalDate.of(2026, 11, 30)) } }
        assertThrows(GlValidationException::class.java) { runBlocking { bank.createAccount("Otra", "B", "123456", "USD", "4.1", bd("0"), LocalDate.of(2026, 11, 30)) } }   // no es activo
        assertThrows(GlValidationException::class.java) { runBlocking { bank.createAccount("Otra", "B", "123456", "USD", "1.1.1", bd("0"), LocalDate.of(2026, 11, 30)) } } // no imputable
        assertThrows(GlValidationException::class.java) { runBlocking { bank.createAccount("Otra", "B", "12", "USD", "1.1.1.01", bd("0"), LocalDate.of(2026, 11, 30)) } }
        assertFalse(audit.events.any { it.after?.values?.any { v -> v.toString().contains("2200123456") } == true })
        Unit
    }

    @Test fun `flujo completo - importar, conciliar, comision del banco y estado conciliado`() = runBlocking {
        val a = setup()
        gl.post(PostEntryCommand(LocalDate.of(2026, 11, 30), "Apertura", listOf(JournalLine(glId("1.1.1.02"), bd("1000"), bd("0")), JournalLine(glId("3.1"), bd("0"), bd("1000")))))
        entry("2026-12-02", "1.1.1.02", "4.1", "500.00")   // depósito registrado en libros
        entry("2026-12-05", "5.2.6", "1.1.1.02", "200.00") // cheque girado
        val csv = "fecha,descripcion,referencia,debito,credito\n2026-12-03,Deposito cliente,D1,,500.00\n2026-12-08,Cheque 100,C1,200.00,\n2026-12-10,Comision mensual,,5.00,\n"
        assertEquals(ImportResult(3, 0), bank.importCsv(a.id, csv))
        assertEquals(ImportResult(0, 3), bank.importCsv(a.id, csv)) // idempotente
        assertEquals(2, bank.autoMatch(a.id))
        val rec1 = bank.reconciliation(a.id, LocalDate.of(2026, 12, 31))
        assertEquals(1, rec1.unmatchedBank.size); assertTrue(rec1.reconciled); assertFalse(rec1.complete); assertEquals(bd("-5.00"), rec1.unmatchedBank[0].amount)
        // la comisión solo existe en el banco: se asienta y concilia
        bank.postAndMatch(rec1.unmatchedBank[0].id, "5.2.6", "Comisión bancaria")
        val rec2 = bank.reconciliation(a.id, LocalDate.of(2026, 12, 31))
        assertTrue(rec2.complete, rec2.toString()); assertEquals(bd("1295.00"), rec2.bankBalance); assertEquals(bd("1295.00"), rec2.bookBalance)
        assertTrue(rec2.unmatchedBank.isEmpty() && rec2.unmatchedBook.isEmpty())
        // idempotente: no se vuelve a asentar
        assertThrows(GlConflictException::class.java) { runBlocking { bank.postAndMatch(rec1.unmatchedBank[0].id, "5.2.6") } }
        assertTrue(audit.events.any { it.action == "BANK_AUTO_MATCH" } && audit.events.any { it.action == "BANK_POSTED_AND_MATCHED" })
    }

    @Test fun `un cheque girado sin cobrar queda como partida pendiente y la diferencia es cero`() = runBlocking {
        val a = setup()
        gl.post(PostEntryCommand(LocalDate.of(2026, 11, 30), "Apertura", listOf(JournalLine(glId("1.1.1.02"), bd("1000"), bd("0")), JournalLine(glId("3.1"), bd("0"), bd("1000")))))
        entry("2026-12-05", "5.2.6", "1.1.1.02", "200.00")
        val r = bank.reconciliation(a.id, LocalDate.of(2026, 12, 31))
        assertEquals(1, r.unmatchedBook.size); assertEquals(bd("-200.00"), r.unmatchedBook[0].amount)
        assertTrue(r.reconciled) // banco 1000 + (-200 pendiente) = libro 800
    }

    @Test fun `conciliacion manual valida cuenta, importe y exclusividad, y se puede deshacer`() = runBlocking {
        val a = setup()
        entry("2026-12-02", "1.1.1.02", "4.1", "500.00"); entry("2026-12-02", "1.1.1.02", "4.1", "300.00")
        bank.importCsv(a.id, "fecha,descripcion,monto\n2026-12-02,D,500.00\n2026-12-02,E,300.00\n")
        val lines = bank.lines(a.id, null, 10, 0); val book = repo.unmatchedBook(tenant, a.glAccountId, a.openingDate, LocalDate.of(2026, 12, 31))
        val l500 = lines.first { it.amount.compareTo(bd("500")) == 0 }; val b500 = book.first { it.amount.compareTo(bd("500")) == 0 }; val b300 = book.first { it.amount.compareTo(bd("300")) == 0 }
        assertThrows(GlValidationException::class.java) { runBlocking { bank.match(l500.id, b300.glLineId) } } // importes distintos
        bank.match(l500.id, b500.glLineId)
        assertThrows(GlConflictException::class.java) { runBlocking { bank.match(l500.id, b500.glLineId) } }  // ya conciliada
        bank.unmatch(l500.id); assertEquals(StatementStatus.UNMATCHED, repo.line(tenant, l500.id)!!.status)
        assertThrows(GlConflictException::class.java) { runBlocking { bank.unmatch(l500.id) } }
        bank.ignore(l500.id, "duplicado informado por el banco"); assertEquals(StatementStatus.IGNORED, repo.line(tenant, l500.id)!!.status)
        assertThrows(GlValidationException::class.java) { runBlocking { bank.ignore(lines[1].id, " ") } }
        Unit
    }

    @Test fun `solo OWNER y aislamiento por tenant`() = runBlocking {
        val a = setup()
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
        assertThrows(GlForbiddenException::class.java) { runBlocking { bank.accounts() } }
        principal.principal = AuthenticatedPrincipal(user, UUID.randomUUID(), "OWNER")
        assertThrows(GlNotFoundException::class.java) { runBlocking { bank.reconciliation(a.id, LocalDate.of(2026, 12, 31)) } }
        assertTrue(bank.accounts().isEmpty())
    }
}
