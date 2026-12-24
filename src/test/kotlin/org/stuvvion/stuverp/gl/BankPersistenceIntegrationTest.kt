package org.stuvvion.stuverp.gl

import io.r2dbc.postgresql.PostgresqlConnectionConfiguration
import io.r2dbc.postgresql.PostgresqlConnectionFactory
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.core.io.ClassPathResource
import org.springframework.r2dbc.connection.R2dbcTransactionManager
import org.springframework.r2dbc.connection.init.ResourceDatabasePopulator
import org.springframework.r2dbc.core.DatabaseClient
import org.stuvvion.stuverp.core.model.bank.StatementStatus
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.service.bank.BankService
import org.stuvvion.stuverp.core.service.bank.ImportResult
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.gl.PostEntryCommand
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.infrastructure.persistence.bank.R2dbcBankAdapter
import org.stuvvion.stuverp.infrastructure.persistence.gl.R2dbcGlAdapter
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrAuditAdapter
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrUnitOfWork
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Bancos y conciliación contra PostgreSQL real (SQL, restricciones, unicidad de partidas, aislamiento). Se omite sin Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BankPersistenceIntegrationTest {
    companion object { @Container @JvmStatic val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine") }

    private lateinit var db: DatabaseClient
    private lateinit var glRepo: R2dbcGlAdapter
    private lateinit var bankRepo: R2dbcBankAdapter
    private lateinit var gl: GlService
    private lateinit var bank: BankService
    private var tenant = UUID.randomUUID(); private val user = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(user, tenant, "OWNER"))
    private fun bd(s: String) = BigDecimal(s)

    @BeforeAll
    fun setUp() {
        val cf = PostgresqlConnectionFactory(PostgresqlConnectionConfiguration.builder().host(postgres.host).port(postgres.firstMappedPort)
            .database(postgres.databaseName).username(postgres.username).password(postgres.password).build())
        val populator = ResourceDatabasePopulator(ClassPathResource("db/migration/V1__core.sql"), ClassPathResource("db/migration/V2__hr.sql"), ClassPathResource("db/migration/V3__erp.sql"))
        populator.populate(cf).block(); populator.populate(cf).block()
        db = DatabaseClient.create(cf); glRepo = R2dbcGlAdapter(db); bankRepo = R2dbcBankAdapter(db)
        val audit = R2dbcHrAuditAdapter(db); val uow = R2dbcHrUnitOfWork(R2dbcTransactionManager(cf))
        val access = org.stuvvion.stuverp.core.service.erp.ErpAccessService(principal, org.stuvvion.stuverp.infrastructure.persistence.erp.R2dbcErpRoleGrantAdapter(db), audit, uow)
        gl = GlService(access, glRepo, audit, uow, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
        bank = BankService(access, bankRepo, glRepo, gl, audit, uow)
    }

    @BeforeEach fun freshTenant() { tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER") }

    private suspend fun id(code: String) = glRepo.accountByCode(tenant, code)!!.id
    private suspend fun entry(d: String, debit: String, credit: String, amt: String) =
        gl.post(PostEntryCommand(LocalDate.parse(d), "mov", listOf(JournalLine(id(debit), bd(amt), bd("0")), JournalLine(id(credit), bd("0"), bd(amt)))))

    @Test fun `importa, concilia, asienta la comision y cuadra contra la base real`() = runBlocking {
        gl.seedChart()
        val acc = bank.createAccount("Operativa", "Banco", "2200123456", "USD", "1.1.1.02", bd("1000.00"), LocalDate.of(2026, 11, 30))
        gl.post(PostEntryCommand(LocalDate.of(2026, 11, 30), "Apertura", listOf(JournalLine(id("1.1.1.02"), bd("1000"), bd("0")), JournalLine(id("3.1"), bd("0"), bd("1000")))))
        entry("2026-12-02", "1.1.1.02", "4.1", "500.00"); entry("2026-12-05", "5.2.6", "1.1.1.02", "200.00")
        val csv = "fecha,descripcion,referencia,debito,credito\n2026-12-03,Deposito,D1,,500.00\n2026-12-08,Cheque,C1,200.00,\n2026-12-10,Comision,,5.00,\n2026-12-10,Comision,,5.00,\n"
        assertEquals(ImportResult(4, 0), bank.importCsv(acc.id, csv)); assertEquals(ImportResult(0, 4), bank.importCsv(acc.id, csv))
        assertEquals(2, bank.autoMatch(acc.id))
        val r1 = bank.reconciliation(acc.id, LocalDate.of(2026, 12, 31))
        assertEquals(2, r1.unmatchedBank.size); assertTrue(r1.reconciled); assertFalse(r1.complete)
        r1.unmatchedBank.forEach { bank.postAndMatch(it.id, "5.2.6", "Comisión") }
        val r2 = bank.reconciliation(acc.id, LocalDate.of(2026, 12, 31))
        assertTrue(r2.complete, r2.toString()); assertEquals(bd("1290.00"), r2.bankBalance); assertEquals(bd("1290.00"), r2.bookBalance)
        assertTrue(bank.lines(acc.id, StatementStatus.UNMATCHED, 10, 0).isEmpty())
        // corte anterior a la comisión: los movimientos de después no cuentan
        val r3 = bank.reconciliation(acc.id, LocalDate.of(2026, 12, 4))
        assertEquals(bd("1500.00"), r3.bankBalance)
    }

    @Test fun `una partida del libro solo se concilia una vez y la base lo impone`() = runBlocking {
        gl.seedChart()
        val acc = bank.createAccount("Operativa", "Banco", "2200123456", "USD", "1.1.1.02", bd("0"), LocalDate.of(2026, 11, 30))
        entry("2026-12-02", "1.1.1.02", "4.1", "50.00")
        bank.importCsv(acc.id, "fecha,descripcion,monto\n2026-12-02,A,50.00\n2026-12-02,B,50.00\n")
        val book = bankRepo.unmatchedBook(tenant, acc.glAccountId, acc.openingDate, LocalDate.of(2026, 12, 31)).single()
        val (l1, l2) = bank.lines(acc.id, null, 10, 0)
        bank.match(l1.id, book.glLineId)
        assertThrows(GlConflictException::class.java) { runBlocking { bank.match(l2.id, book.glLineId) } }
        // la restricción CHECK impide un estado incoherente aunque se salte el servicio
        assertThrows(Exception::class.java) { runBlocking { db.sql("UPDATE bank_statement_lines SET status = 'MATCHED' WHERE id = :i").bind("i", l2.id).fetch().rowsUpdated().block() } }
        bank.unmatch(l1.id); bank.match(l2.id, book.glLineId)
        Unit
    }

    @Test fun `otro tenant no accede a cuentas ni extractos`() = runBlocking {
        gl.seedChart()
        val acc = bank.createAccount("Operativa", "Banco", "2200123456", "USD", "1.1.1.02", bd("0"), LocalDate.of(2026, 11, 30))
        bank.importCsv(acc.id, "fecha,descripcion,monto\n2026-12-02,A,50.00\n")
        principal.principal = AuthenticatedPrincipal(user, UUID.randomUUID(), "OWNER")
        assertTrue(bank.accounts().isEmpty())
        assertThrows(GlNotFoundException::class.java) { runBlocking { bank.lines(acc.id, null, 10, 0) } }
        Unit
    }
}
