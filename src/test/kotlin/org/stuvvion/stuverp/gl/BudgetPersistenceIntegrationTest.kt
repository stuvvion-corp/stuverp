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
import org.stuvvion.stuverp.core.model.budget.*
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.budget.BudgetService
import org.stuvvion.stuverp.core.service.inventory.InventoryService as Inv
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.infrastructure.persistence.erp.R2dbcErpRoleGrantAdapter
import org.stuvvion.stuverp.infrastructure.persistence.gl.R2dbcGlAdapter
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrAuditAdapter
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrUnitOfWork
import org.stuvvion.stuverp.infrastructure.persistence.inventory.R2dbcInventoryAdapter
import org.stuvvion.stuverp.infrastructure.persistence.purchasing.R2dbcPurchasingAdapter
import org.stuvvion.stuverp.infrastructure.persistence.receivables.R2dbcReceivablesAdapter
import org.stuvvion.stuverp.infrastructure.persistence.budget.R2dbcBudgetAdapter
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Presupuestos contra PostgreSQL real: SQL, restricciones y ejecución contra el mayor. Se omite sin Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BudgetPersistenceIntegrationTest {
    companion object { @Container @JvmStatic val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine") }

    private lateinit var db: DatabaseClient
    private lateinit var bud: BudgetService
    private lateinit var gl: GlService
    private var tenant = UUID.randomUUID(); private val user = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(user, tenant, "OWNER"))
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
        val inv = Inv(access, R2dbcInventoryAdapter(db), au, u, gl)
        bud = BudgetService(access, R2dbcBudgetAdapter(db), gl, ReceivablesService(access, R2dbcReceivablesAdapter(db), gl, au, u),
            PurchasingService(access, R2dbcPurchasingAdapter(db), inv, gl, au, u, org.stuvvion.stuverp.core.port.output.approval.ApprovalGate.None), au, u)
    }
    @BeforeEach fun freshTenant() { tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER") }

    @Test fun `ciclo completo, restricciones de la BD y ejecucion contra el mayor`() = runBlocking {
        gl.seedChart()
        val b = bud.create("P26", 2026, (1..12).map { BudgetLine("4.1", it, bd("1000")) })
        assertThrows(GlConflictException::class.java) { runBlocking { bud.create("P26", 2026, listOf(BudgetLine("4.1", 1, bd("1")))) } }
        bud.updateLines(b.id, (1..12).map { BudgetLine("4.1", it, bd("1200")) })
        assertEquals(12, bud.lines(b.id).size)
        assertThrows(GlForbiddenException::class.java) { runBlocking { bud.approve(b.id) } }                       // OWNER creó: no se autoaprueba
        val r = runCatching { db.sql("UPDATE bud_budgets SET status = 'APPROVED', approved_by = created_by WHERE id = :id").bind("id", b.id).fetch().rowsUpdated().block() }
        assertTrue(r.isFailure, "la BD debe rechazar la autoaprobación")
        Unit
    }

    @Test fun `ejecucion y aislamiento por tenant`() = runBlocking {
        gl.seedChart(); val b = bud.create("P", 2026, (1..12).map { BudgetLine("4.1", it, bd("1000")) })
        gl.postAutomatic(LocalDate.of(2026, 1, 15), "venta", "T", "v1", listOf("1.1.1.02" to (bd("1500") to BigDecimal.ZERO), "4.1" to (BigDecimal.ZERO to bd("1500"))))
        val e = bud.execution(b.id, 1); assertEquals(0, bd("1500").compareTo(e.actualRevenue)); assertEquals(0, bd("1000").compareTo(e.budgetRevenue))
        val cf = bud.cashFlow(java.time.YearMonth.of(2026, 2), 2); assertEquals(0, bd("1500").compareTo(cf.openingCash))
        tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER")
        assertThrows(GlNotFoundException::class.java) { runBlocking { bud.lines(b.id) } }
        assertTrue(bud.budgets().isEmpty())
        Unit
    }
}
