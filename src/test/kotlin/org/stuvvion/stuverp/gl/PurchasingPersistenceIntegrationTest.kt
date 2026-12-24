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

/** Compras contra PostgreSQL real: SQL, restricciones, asientos y concurrencia de pagos y recepciones. Se omite sin Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PurchasingPersistenceIntegrationTest {
    companion object { @Container @JvmStatic val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine") }

    private lateinit var db: DatabaseClient
    private lateinit var pur: PurchasingService
    private lateinit var inv: InventoryService
    private lateinit var gl: GlService
    private var tenant = UUID.randomUUID(); private val user = UUID.randomUUID(); private val approver = UUID.randomUUID()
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
        inv = InventoryService(access, R2dbcInventoryAdapter(db), au, u, gl)
        pur = PurchasingService(access, R2dbcPurchasingAdapter(db), inv, gl, au, u, org.stuvvion.stuverp.core.port.output.approval.ApprovalGate.None)
    }
    @BeforeEach fun freshTenant() { tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER") }

    private suspend fun received(qty: String = "10", cost: String = "5"): Triple<PurchaseOrder, UUID, Supplier> {
        gl.seedChart(); val w = inv.createWarehouse("W", "w"); val i = inv.createItem("A", "a", "UN", BigDecimal.ZERO)
        val s = pur.createSupplier("1790012345001", "Proveedor SA", null, 30)
        val po = pur.createOrder(s.id, d, listOf(NewPoLine(i.id, bd(qty), bd(cost))))
        principal.principal = AuthenticatedPrincipal(approver, tenant, "OWNER"); pur.approve(po.id)
        principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER")
        return Triple(pur.receive(po.id, "GR-1", w.id, d, listOf(ReceiptLine(1, bd(qty)))), w.id, s)
    }

    @Test fun `flujo real - aprobacion distinta, recepcion, factura, pago y mayor cuadrado`() = runBlocking {
        val (po, _, s) = received()
        assertEquals(PoStatus.RECEIVED, po.status); assertEquals(approver, po.approvedBy)
        val b = pur.registerBill(s.id, po.id, "F-1", d, bd("52"), bd("7.80"))
        pur.pay(b.id, bd("59.80"), d)
        assertTrue(pur.bills(true).isEmpty())
        assertEquals(1, pur.billsBetween(d, d).size); assertTrue(pur.billsBetween(d.plusDays(1), d.plusDays(5)).isEmpty())
        val tb = gl.trialBalance(null, d.plusDays(1)); assertTrue(tb.balanced)
        fun bal(c: String) = tb.rows.first { it.code == c }.let { it.debit - it.credit }
        assertEquals(0, bd("50").compareTo(bal("1.1.4.01"))); assertEquals(0, bd("2").compareTo(bal("5.1")))
        assertEquals(0, BigDecimal.ZERO.compareTo(bal("2.1.1.01"))); assertEquals(0, bd("-59.80").compareTo(bal("1.1.1.02")))
        assertThrows(GlConflictException::class.java) { runBlocking { pur.registerBill(s.id, null, "F-1", d, bd("1"), bd("0"), "5.2.6") } }   // factura duplicada
        Unit
    }

    @Test fun `la BD rechaza que el aprobador sea el creador`() = runBlocking {
        gl.seedChart(); val i = inv.createItem("B", "b", "UN", BigDecimal.ZERO)
        val s = pur.createSupplier("1790012345001", "Proveedor SA", null); val po = pur.createOrder(s.id, d, listOf(NewPoLine(i.id, bd("1"), bd("1"))))
        assertThrows(GlForbiddenException::class.java) { runBlocking { pur.approve(po.id) } }
        val r = runCatching { db.sql("UPDATE pur_orders SET approved_by = created_by WHERE id = :id").bind("id", po.id).fetch().rowsUpdated().block() }
        assertTrue(r.isFailure)
        Unit
    }

    @Test fun `pagos concurrentes nunca exceden el saldo y recepciones repetidas se aplican una vez`() = runBlocking {
        val (po, wh, s) = received("10", "3")                                                      // 30
        val b = pur.registerBill(s.id, po.id, "F-C", d, bd("30"), bd("0"))
        val results = (1..8).map { async(Dispatchers.Default) { runCatching { pur.pay(b.id, bd("10"), d) } } }.awaitAll()
        assertEquals(3, results.count { it.isSuccess }, "solo caben 3 pagos de 10 sobre 30")
        assertTrue(results.filter { it.isFailure }.all { it.exceptionOrNull() is GlConflictException })
        assertTrue(pur.bills().single().outstanding.signum() == 0)
        val (po2, wh2, _) = run { principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER"); val i = inv.createItem("Z", "z", "UN", BigDecimal.ZERO)
            val o = pur.createOrder(s.id, d, listOf(NewPoLine(i.id, bd("10"), bd("1")))); principal.principal = AuthenticatedPrincipal(approver, tenant, "OWNER"); pur.approve(o.id)
            principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER"); Triple(o, wh, s) }
        val rs = (1..6).map { async(Dispatchers.Default) { runCatching { pur.receive(po2.id, "SAME", wh2, d, listOf(ReceiptLine(1, bd("4")))) } } }.awaitAll()
        assertTrue(rs.all { it.isSuccess })
        assertEquals(0, bd("4").compareTo(pur.order(po2.id).lines[0].receivedQty), "la misma referencia de recepción solo cuenta una vez")
        Unit
    }
}
