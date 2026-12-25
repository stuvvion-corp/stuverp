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
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrAuditAdapter
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrUnitOfWork
import org.stuvvion.stuverp.infrastructure.persistence.inventory.R2dbcInventoryAdapter
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Inventario contra PostgreSQL real: SQL, restricciones y, sobre todo, concurrencia de salidas. Se omite sin Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InventoryPersistenceIntegrationTest {
    companion object { @Container @JvmStatic val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine") }

    private lateinit var db: DatabaseClient
    private lateinit var inv: InventoryService
    private var tenant = UUID.randomUUID(); private val user = UUID.randomUUID()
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
        inv = InventoryService(org.stuvvion.stuverp.core.service.erp.ErpAccessService(principal, org.stuvvion.stuverp.infrastructure.persistence.erp.R2dbcErpRoleGrantAdapter(db), au, u), R2dbcInventoryAdapter(db), au, u,
            org.stuvvion.stuverp.core.service.gl.GlService(org.stuvvion.stuverp.core.service.erp.ErpAccessService(principal, org.stuvvion.stuverp.infrastructure.persistence.erp.R2dbcErpRoleGrantAdapter(db), au, u), org.stuvvion.stuverp.infrastructure.persistence.gl.R2dbcGlAdapter(db), au, u, java.time.Clock.systemUTC()))
    }
    @BeforeEach fun freshTenant() { tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER") }

    @Test fun `flujo completo - recibir, trasladar, ajustar, kardex y valoracion`() = runBlocking {
        val i = inv.createItem("SKU-1", "Resma", "u", bd("5")); val a = inv.createWarehouse("A", "Principal"); val b = inv.createWarehouse("B", "Sur")
        inv.receive(i.id, a.id, bd("10"), bd("3.00"), d, sourceRef = "OC-1"); inv.receive(i.id, a.id, bd("10"), bd("5.00"), d)
        assertEquals(1L, inv.receive(i.id, a.id, bd("10"), bd("3.00"), d, sourceRef = "OC-1").number) // idempotente por origen
        inv.transfer(i.id, a.id, b.id, bd("8"), d, "T1", "TR-1")
        inv.adjustToCount(i.id, b.id, bd("7"), d, "merma")
        assertEquals(bd("12.000"), inv.stock(i.id, a.id).single().quantity); assertEquals(bd("7.000"), inv.stock(i.id, b.id).single().quantity)
        assertEquals(bd("76.00"), inv.valuation().totalValue) // 12*4 + 7*4
        assertEquals(5, inv.kardex(i.id, null, d, d).size)
        assertTrue(inv.lowStock().isEmpty()) // 12 y 7 superan el mínimo de 5
    }

    @Test fun `salidas concurrentes nunca dejan stock negativo`() = runBlocking {
        val i = inv.createItem("SKU-C", "Concurrente", "u", bd("0")); val w = inv.createWarehouse("C", "Central")
        inv.receive(i.id, w.id, bd("10"), bd("1.00"), d)
        val results = (1..25).map { async(Dispatchers.Default) { runCatching { inv.issue(i.id, w.id, bd("1"), d) } } }.awaitAll()
        assertEquals(10, results.count { it.isSuccess }, "solo caben 10 salidas de 1 unidad")
        assertTrue(results.filter { it.isFailure }.all { it.exceptionOrNull() is GlConflictException })
        assertEquals(bd("0.000"), inv.stock(i.id, w.id).single().quantity)
        val k = inv.kardex(i.id, w.id, d, d); assertEquals(11, k.size); assertEquals(11, k.map { it.number }.toSet().size) // numeración sin repetidos
    }

    @Test fun `la base impone stock no negativo y movimientos huerfanos`() = runBlocking {
        val i = inv.createItem("SKU-D", "Directo", "u", bd("0")); val w = inv.createWarehouse("D", "Dir")
        inv.receive(i.id, w.id, bd("1"), bd("1"), d)
        assertThrows(Exception::class.java) { runBlocking { db.sql("UPDATE inv_stock SET quantity = -1 WHERE item_id = :i").bind("i", i.id).fetch().rowsUpdated().block() } }
        assertThrows(Exception::class.java) { runBlocking { db.sql("INSERT INTO inv_movements (id, tenant_id, number, item_id, warehouse_id, type, quantity, unit_cost, total_cost, move_date, source, created_by) VALUES (gen_random_uuid(), :t, 999, gen_random_uuid(), :w, 'RECEIPT', 1, 1, 1, CURRENT_DATE, 'X', :u)").bind("t", tenant).bind("w", w.id).bind("u", user).fetch().rowsUpdated().block() } }
        Unit
    }

    @Test fun `otro tenant no ve catalogos ni existencias`() = runBlocking {
        val i = inv.createItem("SKU-T", "Tenant", "u", bd("0")); val w = inv.createWarehouse("T", "Tenant")
        inv.receive(i.id, w.id, bd("3"), bd("1"), d)
        principal.principal = AuthenticatedPrincipal(user, UUID.randomUUID(), "OWNER")
        assertTrue(inv.items(true).isEmpty() && inv.warehouses().isEmpty() && inv.stock().isEmpty())
        assertThrows(GlNotFoundException::class.java) { runBlocking { inv.kardex(i.id, null, d, d) } }
        Unit
    }
}
