package org.stuvvion.stuverp.gl

import io.r2dbc.postgresql.PostgresqlConnectionConfiguration
import io.r2dbc.postgresql.PostgresqlConnectionFactory
import io.r2dbc.spi.ConnectionFactory
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.core.io.ClassPathResource
import org.springframework.r2dbc.connection.R2dbcTransactionManager
import org.springframework.r2dbc.connection.init.ResourceDatabasePopulator
import org.springframework.r2dbc.core.DatabaseClient
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.gl.PostEntryCommand
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.infrastructure.persistence.gl.R2dbcGlAdapter
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrAuditAdapter
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrUnitOfWork
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Libro mayor contra PostgreSQL real: SQL, restricciones, numeración, idempotencia y aislamiento. Se omite sin Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GlPersistenceIntegrationTest {
    companion object {
        @Container @JvmStatic val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine")
    }

    private lateinit var cf: ConnectionFactory
    private lateinit var db: DatabaseClient
    private lateinit var repo: R2dbcGlAdapter
    private var tenant = UUID.randomUUID(); private val user = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(user, tenant, "OWNER"))
    private val d = LocalDate.of(2026, 12, 10)
    private fun bd(s: String) = BigDecimal(s)

    private lateinit var svc: GlService
    private lateinit var access: org.stuvvion.stuverp.core.service.erp.ErpAccessService

    /** Un tenant nuevo por prueba: las pruebas no dependen del orden ni de datos ajenos. */
    @org.junit.jupiter.api.BeforeEach fun freshTenant() { tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER") }

    @BeforeAll
    fun setUp() {
        cf = PostgresqlConnectionFactory(PostgresqlConnectionConfiguration.builder().host(postgres.host).port(postgres.firstMappedPort)
            .database(postgres.databaseName).username(postgres.username).password(postgres.password).build())
        val populator = ResourceDatabasePopulator(ClassPathResource("db/migration/V1__core.sql"), ClassPathResource("db/migration/V2__hr.sql"), ClassPathResource("db/migration/V3__erp.sql"))
        populator.populate(cf).block(); populator.populate(cf).block() // idempotente: el arranque lo aplica siempre
        db = DatabaseClient.create(cf)
        repo = R2dbcGlAdapter(db)
        val u = R2dbcHrUnitOfWork(R2dbcTransactionManager(cf)); val au = R2dbcHrAuditAdapter(db)
        access = org.stuvvion.stuverp.core.service.erp.ErpAccessService(principal, org.stuvvion.stuverp.infrastructure.persistence.erp.R2dbcErpRoleGrantAdapter(db), au, u)
        svc = GlService(access, repo, au, u, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    }

    private suspend fun id(code: String) = repo.accountByCode(tenant, code)!!.id

    @Test fun `flujo completo - plan, asientos, reverso, periodos y estados`() = runBlocking {
        svc.seedChart(); assertEquals(0, svc.seedChart()); assertTrue(svc.accounts().size > 40)
        val e1 = svc.post(PostEntryCommand(d, "Factura", listOf(
            JournalLine(id("1.1.2.01"), bd("1150.00"), bd("0")), JournalLine(id("4.1"), bd("0"), bd("1000.00")), JournalLine(id("2.1.2.01"), bd("0"), bd("150.00")))))
        val e2 = svc.post(PostEntryCommand(d, "Gasto", listOf(JournalLine(id("5.2.6"), bd("300.00"), bd("0")), JournalLine(id("1.1.1.02"), bd("0"), bd("300.00")))))
        assertEquals(e1.number + 1, e2.number)
        val back = svc.entry(e1.id)
        assertEquals(3, back.lines.size); assertEquals(bd("1150.00"), back.lines[0].debit)

        // idempotencia por origen (restricción única + consulta)
        val c = PostEntryCommand(d, "Auto", listOf(JournalLine(id("1.1.1.01"), bd("5"), bd("0")), JournalLine(id("4.3"), bd("0"), bd("5"))), "EINVOICE", "KEY-1")
        assertEquals(svc.post(c).id, svc.post(c).id)

        val bs = svc.balanceSheet(d)
        assertTrue(bs.balanced, bs.toString()); assertEquals(bd("700.00") + bd("5"), bs.currentResult)
        assertEquals(bd("1000.00") + bd("5"), svc.incomeStatement(LocalDate.of(2026, 12, 1), d).revenue)
        assertTrue(svc.trialBalance(null, d).balanced)

        // mayor de una cuenta
        val (acc, lines) = svc.ledger("1.1.2.01", LocalDate.of(2026, 12, 1), d)
        assertEquals("Clientes", acc.name); assertEquals(1, lines.size)

        // reverso + período cerrado
        val r = svc.reverse(e2.id, d, "error")
        assertEquals(e2.id, r.reversalOf)
        assertEquals(r.id, svc.reverse(e2.id, d, "otra vez").id)
        svc.closePeriod(2026, 12)
        assertThrows(GlConflictException::class.java) { runBlocking { svc.post(PostEntryCommand(d, "tarde", listOf(JournalLine(id("1.1.1.01"), bd("1"), bd("0")), JournalLine(id("4.3"), bd("0"), bd("1"))))) } }
        svc.reopenPeriod(2026, 12)
        assertEquals(4, svc.entries(LocalDate.of(2026, 12, 1), d, 50, 0).size)
    }

    @Test fun `la base rechaza lineas con ambos lados, importes negativos y asientos huerfanos`() = runBlocking {
        svc.seedChart(); val a = id("1.1.1.01")
        val e = svc.post(PostEntryCommand(d, "base", listOf(JournalLine(a, bd("1"), bd("0")), JournalLine(id("4.3"), bd("0"), bd("1")))))
        fun insert(debit: String, credit: String, entry: UUID = e.id, no: Int = 99) = runBlocking {
            db.sql("INSERT INTO gl_journal_lines (id, tenant_id, entry_id, line_no, account_id, debit, credit) VALUES (gen_random_uuid(), :t, :e, :n, :a, :d, :c)")
                .bind("t", tenant).bind("e", entry).bind("n", no).bind("a", a).bind("d", bd(debit)).bind("c", bd(credit)).fetch().rowsUpdated().block()
        }
        assertThrows(Exception::class.java) { insert("5", "5") }
        assertThrows(Exception::class.java) { insert("-5", "0") }
        assertThrows(Exception::class.java) { insert("0", "0") }
        assertThrows(Exception::class.java) { insert("5", "0", entry = UUID.randomUUID()) }
        Unit
    }

    @Test fun `otro tenant no ve cuentas, asientos ni saldos`() = runBlocking {
        svc.seedChart()
        val e = svc.post(PostEntryCommand(d, "x", listOf(JournalLine(id("1.1.1.01"), bd("2"), bd("0")), JournalLine(id("4.3"), bd("0"), bd("2")))))
        principal.principal = AuthenticatedPrincipal(user, UUID.randomUUID(), "OWNER")
        try {
            assertTrue(svc.accounts(true).isEmpty()); assertTrue(svc.trialBalance(null, d).rows.isEmpty())
            assertThrows(GlNotFoundException::class.java) { runBlocking { svc.entry(e.id) } }
            assertEquals(1L, repo.nextEntryNumber(principal.principal.tenantId)) // numeración independiente por tenant
        } finally { principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER") }
    }

    @Test fun `los roles se guardan en la base y habilitan solo lo suyo`() = runBlocking {
        val bob = UUID.randomUUID()
        svc.seedChart()
        access.grant(bob, org.stuvvion.stuverp.core.model.erp.ErpRole.ERP_AUDITOR)
        assertThrows(GlConflictException::class.java) { runBlocking { access.grant(bob, org.stuvvion.stuverp.core.model.erp.ErpRole.ERP_AUDITOR) } }
        assertEquals(1, access.list().size)
        principal.principal = AuthenticatedPrincipal(bob, tenant, "MEMBER")
        assertTrue(svc.accounts().isNotEmpty())                                  // lectura permitida
        assertThrows(GlForbiddenException::class.java) { runBlocking { svc.closePeriod(2026, 12) } } // cierre no
        principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER")
        access.revoke(bob, org.stuvvion.stuverp.core.model.erp.ErpRole.ERP_AUDITOR)
        principal.principal = AuthenticatedPrincipal(bob, tenant, "MEMBER")
        assertThrows(GlForbiddenException::class.java) { runBlocking { svc.accounts() } }
        Unit
    }
}
