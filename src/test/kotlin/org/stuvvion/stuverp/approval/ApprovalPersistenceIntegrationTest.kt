package org.stuvvion.stuverp.approval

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
import org.stuvvion.stuverp.core.model.approval.ApprovalStatus
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.service.approval.ApprovalService
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.org.LegalEntityService
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.infrastructure.persistence.approval.R2dbcApprovalAdapter
import org.stuvvion.stuverp.infrastructure.persistence.erp.R2dbcErpRoleGrantAdapter
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrAuditAdapter
import org.stuvvion.stuverp.infrastructure.persistence.hr.R2dbcHrUnitOfWork
import org.stuvvion.stuverp.infrastructure.persistence.org.R2dbcOrgAdapter
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal
import java.util.UUID

/** Aprobaciones y estructura corporativa contra PostgreSQL real: SQL, restricciones, concurrencia y aislamiento. Se omite sin Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ApprovalPersistenceIntegrationTest {
    companion object { @Container @JvmStatic val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine") }

    private lateinit var db: DatabaseClient
    private lateinit var wf: ApprovalService
    private lateinit var org: LegalEntityService
    private lateinit var access: ErpAccessService
    private var tenant = UUID.randomUUID(); private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private fun bd(s: String) = BigDecimal(s)
    private fun asUser(u: UUID) { principal.principal = AuthenticatedPrincipal(u, tenant, "MEMBER") }

    @BeforeAll
    fun setUp() {
        val cf = PostgresqlConnectionFactory(PostgresqlConnectionConfiguration.builder().host(postgres.host).port(postgres.firstMappedPort)
            .database(postgres.databaseName).username(postgres.username).password(postgres.password).build())
        val populator = ResourceDatabasePopulator(ClassPathResource("db/migration/V1__core.sql"), ClassPathResource("db/migration/V2__hr.sql"), ClassPathResource("db/migration/V3__erp.sql"))
        populator.populate(cf).block(); populator.populate(cf).block()
        db = DatabaseClient.create(cf)
        val au = R2dbcHrAuditAdapter(db); val u = R2dbcHrUnitOfWork(R2dbcTransactionManager(cf))
        access = ErpAccessService(principal, R2dbcErpRoleGrantAdapter(db), au, u)
        wf = ApprovalService(access, R2dbcApprovalAdapter(db), au, u, java.time.Clock.systemUTC())
        org = LegalEntityService(access, R2dbcOrgAdapter(db), au, u)
    }
    @BeforeEach fun freshTenant() { tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }

    @Test fun `flujo de dos pasos, un solo pendiente concurrente y aislamiento entre tenants`() = runBlocking {
        val seller = UUID.randomUUID(); val acc = UUID.randomUUID(); val ctl = UUID.randomUUID()
        access.grant(seller, ErpRole.SALES); access.grant(acc, ErpRole.ACCOUNTANT); access.grant(ctl, ErpRole.FINANCE_CONTROLLER)
        wf.setRule("EXPENSE", 1, bd("0"), "ACCOUNTANT"); wf.setRule("EXPENSE", 2, bd("5000"), "FINANCE_CONTROLLER"); wf.setRule("EXPENSE", 2, bd("5000"), "FINANCE_CONTROLLER")
        assertEquals(2, wf.rules("EXPENSE").size)
        asUser(seller); val doc = UUID.randomUUID()
        val results = (1..8).map { async(Dispatchers.IO) { runCatching { wf.submit("EXPENSE", doc, bd("8000"), "equipos") } } }.awaitAll()
        assertEquals(1, results.count { it.isSuccess }); assertTrue(results.filter { it.isFailure }.all { it.exceptionOrNull() is GlConflictException })
        val req = results.first { it.isSuccess }.getOrThrow()
        asUser(acc); assertEquals(ApprovalStatus.PENDING, wf.approve(req.id, "ok").status)
        asUser(ctl); assertEquals(ApprovalStatus.APPROVED, wf.approve(req.id, null).status)
        val saved = wf.statusOf("EXPENSE", doc)!!; assertEquals(ApprovalStatus.APPROVED, saved.status); assertEquals(2, saved.steps.size); assertTrue(saved.steps.all { it.decidedBy != null })
        // la BD rechaza un paso decidido sin autor
        val bad = runCatching { db.sql("UPDATE wf_request_steps SET decision = 'APPROVED', decided_by = NULL WHERE request_id = :r").bind("r", req.id).fetch().rowsUpdated().block() }
        assertTrue(bad.isFailure)
        asUser(seller); val again = wf.submit("EXPENSE", doc, bd("1"), "otro"); assertEquals(ApprovalStatus.PENDING, again.status)   // el anterior ya no está pendiente
        principal.principal = AuthenticatedPrincipal(owner, UUID.randomUUID(), "OWNER")
        assertTrue(wf.list(null, null).isEmpty()); assertThrows(GlNotFoundException::class.java) { runBlocking { wf.get(req.id) } }
        Unit
    }

    @Test fun `empresas legales, unicidad en BD y aislamiento`() = runBlocking {
        val h = org.createEntity("HOLD", "Holding SA", "1790012345001", "EC", "USD", null)
        org.createEntity("F1", "Filial SA", "0990012345001", "EC", "USD", h.id)
        assertThrows(GlConflictException::class.java) { runBlocking { org.createEntity("F2", "Dup", "0990012345001", "EC", "USD", null) } }
        org.createBranch(h.id, "UIO", "Quito"); assertThrows(GlConflictException::class.java) { runBlocking { org.createBranch(h.id, "UIO", "Otra") } }
        assertEquals(2, org.entities().size); assertEquals(1, org.branches(h.id).size)
        val t1 = tenant; tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER")
        assertTrue(org.entities().isEmpty()); org.createEntity("HOLD", "Otro cliente", "1790012345001", "EC", "USD", null)   // mismo RUC en otro tenant es válido
        assertNotEquals(t1, tenant); Unit
    }
}
