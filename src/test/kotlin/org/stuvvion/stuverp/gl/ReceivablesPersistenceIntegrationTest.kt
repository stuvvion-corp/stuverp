package org.stuvvion.stuverp.gl

import io.r2dbc.postgresql.PostgresqlConnectionConfiguration
import io.r2dbc.postgresql.PostgresqlConnectionFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.purchasing.*
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.purchasing.*
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.infrastructure.persistence.erp.R2dbcErpRoleGrantAdapter
import org.stuvvion.stuverp.infrastructure.persistence.gl.R2dbcGlAdapter
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrAuditAdapter
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrUnitOfWork
import org.stuvvion.stuverp.infrastructure.persistence.inventory.R2dbcInventoryAdapter
import org.stuvvion.stuverp.infrastructure.persistence.purchasing.R2dbcPurchasingAdapter
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Cuentas por cobrar contra PostgreSQL real: SQL, restricciones, asientos y concurrencia de pagos y recepciones. Se omite sin Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ReceivablesPersistenceIntegrationTest {
    companion object { @Container @JvmStatic val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine") }

    private lateinit var db: DatabaseClient
    private lateinit var ar: org.stuvvion.stuverp.core.service.receivables.ReceivablesService
    private lateinit var gl: GlService
    private var tenant = UUID.randomUUID(); private val user = UUID.randomUUID();
    private val principal = FakePrincipal(AuthenticatedPrincipal(user, tenant, "OWNER"))
    private val d = LocalDate.of(2026, 12, 10)
    private fun bd(s: String) = BigDecimal(s)

    @BeforeAll
    fun setUp() {
        val cf = PostgresqlConnectionFactory(PostgresqlConnectionConfiguration.builder().host(postgres.host).port(postgres.firstMappedPort)
            .database(postgres.databaseName).username(postgres.username).password(postgres.password).build())
        val populator = ResourceDatabasePopulator(ClassPathResource("db/migration/V1__core.sql"), ClassPathResource("db/migration/V2__hr.sql"), ClassPathResource("db/migration/V3__erp.sql"))
        populator.populate(cf).block(); populator.populate(cf).block()
        db = DatabaseClient.create(cf)
        val au = R2dbcHrAuditAdapter(db); val u = R2dbcHrUnitOfWork(R2dbcTransactionManager(cf))
        val access = ErpAccessService(principal, R2dbcErpRoleGrantAdapter(db), au, u)
        gl = GlService(access, R2dbcGlAdapter(db), au, u, java.time.Clock.systemUTC())
        ar = org.stuvvion.stuverp.core.service.receivables.ReceivablesService(access, org.stuvvion.stuverp.infrastructure.persistence.receivables.R2dbcReceivablesAdapter(db), gl, au, u)
    }
    @BeforeEach fun freshTenant() { tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER") }


    @Test fun `flujo real - venta, asientos, cobro y cartera cuadran con el mayor`() = runBlocking {
        gl.seedChart(); val c = ar.createCustomer("05", validCedula("171003406"), "Ana", null, creditDays = 15)
        val i = ar.registerInvoice(c.id, "001-001-000000001", d, bd("100"), bd("15"), "EINVOICE", "KEY-1")
        ar.collect(i.id, bd("115"), d.plusDays(3))
        assertTrue(ar.invoices(openOnly = true).isEmpty())
        assertEquals(1, ar.invoicesBetween(d, d).size); assertTrue(ar.invoicesBetween(d.plusDays(1), d.plusDays(5)).isEmpty())
        val tb = gl.trialBalance(null, d.plusDays(10)); assertTrue(tb.balanced)
        fun bal(code: String) = tb.rows.first { it.code == code }.let { it.debit - it.credit }
        assertEquals(0, BigDecimal.ZERO.compareTo(bal("1.1.2.01"))); assertEquals(0, bd("115").compareTo(bal("1.1.1.02")))
        assertEquals(0, bd("-100").compareTo(bal("4.1")))
        Unit
    }

    @Test fun `facturas simultaneas no exceden el cupo y el mismo comprobante se registra una vez`() = runBlocking {
        gl.seedChart(); val c = ar.createCustomer("05", validCedula("171003407"), "Luis", null, creditDays = 0, creditLimit = bd("100"))
        val rs = (1..8).map { n -> async(Dispatchers.Default) { runCatching { ar.registerInvoice(c.id, "F-$n", d, bd("30"), bd("0")) } } }.awaitAll()
        assertEquals(3, rs.count { it.isSuccess }, "30 x 3 = 90 cabe en 100; la cuarta no")
        assertTrue(rs.filter { it.isFailure }.all { it.exceptionOrNull() is GlConflictException })
        val c2 = ar.createCustomer("05", validCedula("171003408"), "Eva", null)
        val same = (1..6).map { async(Dispatchers.Default) { runCatching { ar.registerInvoice(c2.id, "G-1", d, bd("10"), bd("0"), "EINVOICE", "KEY-SAME") } } }.awaitAll()
        assertTrue(same.all { it.isSuccess } && same.map { it.getOrNull()!!.id }.toSet().size == 1)
        assertEquals(1, ar.invoices(c2.id).size)
        val i = ar.invoices(c.id).first()
        val cs = (1..6).map { async(Dispatchers.Default) { runCatching { ar.collect(i.id, bd("15"), d) } } }.awaitAll()
        assertEquals(2, cs.count { it.isSuccess }, "factura de 30: solo caben 2 cobros de 15")
        Unit
    }
}
