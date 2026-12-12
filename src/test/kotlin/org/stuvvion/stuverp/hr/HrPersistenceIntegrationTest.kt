package org.stuvvion.stuverp.hr

import io.r2dbc.postgresql.PostgresqlConnectionConfiguration
import io.r2dbc.postgresql.PostgresqlConnectionFactory
import io.r2dbc.spi.ConnectionFactory
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.assertThrows
import org.springframework.core.io.ClassPathResource
import org.springframework.r2dbc.connection.R2dbcTransactionManager
import org.springframework.r2dbc.connection.init.ResourceDatabasePopulator
import org.springframework.r2dbc.core.DatabaseClient
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.org.CostCenterCommand
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.org.PositionCommand
import org.stuvvion.stuverp.infrastructure.persistence.hr.*
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Adaptadores R2DBC + transacciones reales contra PostgreSQL (Testcontainers). Se omite si no hay Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HrPersistenceIntegrationTest {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine")
    }

    private lateinit var cf: ConnectionFactory
    private lateinit var db: DatabaseClient
    private lateinit var uow: R2dbcHrUnitOfWork
    private lateinit var repo: R2dbcOrgStructureAdapter
    private lateinit var audit: R2dbcHrAuditAdapter
    private lateinit var grants: R2dbcHrRoleGrantAdapter

    @BeforeAll
    fun setUp() {
        cf = PostgresqlConnectionFactory(
            PostgresqlConnectionConfiguration.builder().host(postgres.host).port(postgres.firstMappedPort)
                .database(postgres.databaseName).username(postgres.username).password(postgres.password).build()
        )
        val populator = ResourceDatabasePopulator(ClassPathResource("schema.sql"), ClassPathResource("hr-schema.sql"))
        populator.populate(cf).block()
        populator.populate(cf).block() // idempotencia: el arranque aplica los scripts siempre
        db = DatabaseClient.create(cf)
        uow = R2dbcHrUnitOfWork(R2dbcTransactionManager(cf))
        repo = R2dbcOrgStructureAdapter(db)
        audit = R2dbcHrAuditAdapter(db)
        grants = R2dbcHrRoleGrantAdapter(db)
    }

    private fun services(tenant: UUID, user: UUID = UUID.randomUUID(), role: String = "OWNER", auditPort: HrAuditPort = audit): OrgStructureService {
        val access = HrAccessService(FakePrincipal(AuthenticatedPrincipal(user, tenant, role)), grants, auditPort, uow)
        return OrgStructureService(access, repo, R2dbcHrEmployeeLookupAdapter(db), auditPort, uow)
    }

    private fun company(code: String) = OrgUnitCommand(null, OrgUnitType.COMPANY, code, "Empresa $code", "desc", null, null)

    @Test
    fun `persiste estructura completa y su auditoria jsonb`() = runTest {
        val tenant = UUID.randomUUID()
        val svc = services(tenant)
        val cc = svc.createCostCenter(CostCenterCommand("CC-ADM", "Administración", null))
        val c = svc.createUnit(company("ACME").copy(costCenterId = cc.id))
        val d = svc.createUnit(OrgUnitCommand(c.id, OrgUnitType.DEPARTMENT, "TH", "Talento Humano", null, cc.id, null))
        val p = svc.createPosition(PositionCommand(d.id, "ANALISTA-TH", "Analista de Talento Humano", "Perfil", "Funciones", "Requisitos",
            null, 2, BigDecimal("800.00"), BigDecimal("1200.50")))

        val loaded = repo.findPosition(tenant, p.id)!!
        assertEquals(BigDecimal("1200.50"), loaded.salaryMax)
        assertEquals(2, loaded.headcount)
        assertEquals(p.createdAt, loaded.createdAt)
        assertEquals(listOf("TH"), svc.orgChart()[0].children.map { it.unit.code })

        val events = audit.find(tenant, "POSITION", p.id, null, null, 10)
        assertEquals(1, events.size)
        assertEquals("1200.50", events[0].after!!["salaryMax"])
        assertEquals(4, audit.find(tenant, null, null, null, null, 100).size)
    }

    @Test
    fun `bloqueo optimista con version real en BD`() = runTest {
        val svc = services(UUID.randomUUID())
        val c = svc.createUnit(company("OPT"))
        val v1 = svc.updateUnit(c.id, 0, company("OPT").copy(name = "Nuevo nombre"))
        assertEquals(1, v1.version)
        assertThrows<HrConflictException> { svc.updateUnit(c.id, 0, company("OPT").copy(name = "Pisado")) }
        assertEquals("Nuevo nombre", repo.findUnit(c.tenantId, c.id)!!.name)
    }

    @Test
    fun `si la auditoria falla el cambio se revierte`() = runTest {
        val tenant = UUID.randomUUID()
        val failing = object : HrAuditPort by audit {
            override suspend fun record(event: HrAuditEvent) {
                audit.record(event)
                error("fallo simulado de auditoría")
            }
        }
        val svc = services(tenant, auditPort = failing)
        assertThrows<IllegalStateException> { svc.createUnit(company("ROLLBACK")) }
        assertTrue(repo.listUnits(tenant, true).isEmpty())
        assertTrue(audit.find(tenant, null, null, null, null, 10).isEmpty())
    }

    @Test
    fun `aislamiento por tenant en SQL`() = runTest {
        val a = UUID.randomUUID(); val b = UUID.randomUUID()
        val unit = services(a).createUnit(company("SHARED-CODE"))
        // Mismo código en otro tenant es válido (unicidad por tenant).
        services(b).createUnit(company("SHARED-CODE"))
        assertNull(repo.findUnit(b, unit.id))
        assertEquals(1, repo.listUnits(b, true).size)
        assertTrue(audit.find(b, "ORG_UNIT", unit.id, null, null, 10).isEmpty())
    }

    @Test
    fun `roles de RR HH persistidos por tenant`() = runTest {
        val tenant = UUID.randomUUID(); val owner = UUID.randomUUID(); val user = UUID.randomUUID()
        val access = HrAccessService(FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER")), grants, audit, uow)
        access.grant(user, HrRole.HR_MANAGER)
        assertThrows<HrConflictException> { access.grant(user, HrRole.HR_MANAGER) }
        assertEquals(setOf(HrRole.HR_MANAGER), grants.rolesOf(tenant, user))
        assertTrue(grants.rolesOf(UUID.randomUUID(), user).isEmpty())
        assertEquals(1, access.listGrants().size)
        access.revoke(user, HrRole.HR_MANAGER)
        assertTrue(grants.rolesOf(tenant, user).isEmpty())
        val actions = audit.find(tenant, "USER_ACCESS", user, null, Instant.now().plusSeconds(5), 10).map { it.action }
        assertEquals(listOf("HR_ROLE_GRANTED", "HR_ROLE_REVOKED"), actions.sorted())
    }

    @Test
    fun `responsable valida contra employees del tenant`() = runTest {
        val tenant = UUID.randomUUID(); val emp = UUID.randomUUID()
        db.sql("INSERT INTO tenants (id, name, database_name) VALUES (:id, 't', 'shared')").bind("id", tenant).fetch().rowsUpdated().awaitSingleOrNull()
        db.sql("INSERT INTO employees (id, tenant_id, first_name, last_name, tax_id, base_salary, hired_at) VALUES (:id, :t, 'Ana', 'Paz', :tax, 500, CURRENT_DATE)")
            .bind("id", emp).bind("t", tenant).bind("tax", emp.toString().take(13)).fetch().rowsUpdated().awaitSingleOrNull()
        val c = services(tenant).createUnit(company("MGR").copy(managerEmployeeId = emp))
        assertNotNull(c.managerEmployeeId)
        assertThrows<org.stuvvion.stuverp.core.model.hr.HrValidationException> {
            services(UUID.randomUUID()).createUnit(company("MGR2").copy(managerEmployeeId = emp))
        }
    }
}
