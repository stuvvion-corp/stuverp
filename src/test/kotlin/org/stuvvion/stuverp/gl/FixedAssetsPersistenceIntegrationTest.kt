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

/** Activos fijos contra PostgreSQL real: SQL, restricciones, asientos y concurrencia de pagos y recepciones. Se omite sin Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FixedAssetsPersistenceIntegrationTest {
    companion object { @Container @JvmStatic val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine") }

    private lateinit var db: DatabaseClient
    private lateinit var fa: org.stuvvion.stuverp.core.service.fixedassets.FixedAssetsService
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
        fa = org.stuvvion.stuverp.core.service.fixedassets.FixedAssetsService(access, org.stuvvion.stuverp.infrastructure.persistence.fixedassets.R2dbcFixedAssetsAdapter(db), gl, au, u)
    }
    @BeforeEach fun freshTenant() { tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER") }


    @Test fun `corridas simultaneas del mismo mes aplican una sola cuota y el mayor cuadra`() = runBlocking {
        gl.seedChart(); val a = fa.register("PC-1", "Laptop", "1.2.1.02", LocalDate.of(2026, 10, 10), bd("1200"), BigDecimal.ZERO, 12, "1.1.1.02")
        val rs = (1..8).map { async(Dispatchers.Default) { runCatching { fa.depreciate(2026, 11) } } }.awaitAll()
        assertTrue(rs.all { it.isSuccess })
        assertEquals(1, rs.count { it.getOrNull()!!.assetsDepreciated == 1 }, "solo una corrida aplica la cuota")
        assertEquals(0, bd("100").compareTo(fa.assets().single { it.id == a.id }.accumulated))
        val tb = gl.trialBalance(null, LocalDate.of(2026, 12, 31)); assertTrue(tb.balanced)
        assertEquals(0, bd("100").compareTo(tb.rows.first { it.code == "5.2.4" }.let { it.debit - it.credit }))
        fa.dispose(a.id, LocalDate.of(2026, 12, 1))
        assertEquals(0, fa.depreciate(2026, 12).assetsDepreciated)
        val r = runCatching { db.sql("UPDATE fa_assets SET accumulated = cost + 1 WHERE id = :id").bind("id", a.id).fetch().rowsUpdated().block() }
        assertTrue(r.isFailure, "la BD no admite depreciar por encima de la base")
        Unit
    }
}
