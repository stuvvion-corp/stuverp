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
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.intake.*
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

/** Carga de facturas desde XML del SRI contra PostgreSQL real, incluida la importación simultánea de la misma factura. Se omite sin Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PurchaseIntakePersistenceIntegrationTest {
    companion object { @Container @JvmStatic val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine") }

    private lateinit var db: DatabaseClient
    private lateinit var intake: PurchaseIntakeService
    private lateinit var pur: PurchasingService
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
        pur = PurchasingService(access, R2dbcPurchasingAdapter(db), inv, gl, au, u, org.stuvvion.stuverp.core.port.output.approval.ApprovalGate.None); intake = PurchaseIntakeService(access, pur, u)
    }
    @BeforeEach fun freshTenant() { tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER") }

    private val ruc = "1790012345001"
    private val key = "22122026" + "01" + ruc + "1" + "001001" + "000000123" + "12345678" + "1" + "0"
    private fun xml(seq: String) = """<autorizacion><estado>AUTORIZADO</estado><numeroAutorizacion>$key</numeroAutorizacion><comprobante><![CDATA[<factura><infoTributaria><razonSocial>PROV SA</razonSocial><ruc>$ruc</ruc>
        <claveAcceso>$key</claveAcceso><estab>001</estab><ptoEmi>001</ptoEmi><secuencial>$seq</secuencial></infoTributaria><infoFactura><fechaEmision>22/12/2026</fechaEmision><totalSinImpuestos>100.00</totalSinImpuestos>
        <totalConImpuestos><totalImpuesto><codigo>2</codigo><valor>15.00</valor></totalImpuesto></totalConImpuestos><importeTotal>115.00</importeTotal></infoFactura></factura>]]></comprobante></autorizacion>"""

    @Test fun `importaciones simultaneas de la misma factura dejan un proveedor, una factura y el mayor cuadrado`() = runBlocking {
        gl.seedChart()
        val rs = (1..8).map { async(Dispatchers.Default) { runCatching { intake.importBill(xml("000000123"), "5.2.6") } } }.awaitAll()
        assertTrue(rs.all { it.isSuccess }, rs.mapNotNull { it.exceptionOrNull()?.toString() }.toString())
        assertEquals(1, rs.count { it.getOrNull()!!.status == IntakeStatus.IMPORTED })
        assertEquals(1, pur.suppliers().size); assertEquals(1, pur.bills().size)
        val tb = gl.trialBalance(null, LocalDate.of(2026, 12, 31)); assertTrue(tb.balanced)
        assertEquals(0, bd("100.00").compareTo(tb.rows.first { it.code == "5.2.6" }.let { it.debit - it.credit }))
        // dos facturas distintas de un proveedor nuevo, a la vez
        tenant = UUID.randomUUID(); principal.principal = AuthenticatedPrincipal(user, tenant, "OWNER"); gl.seedChart()
        val two = listOf("000000200", "000000201").map { s -> async(Dispatchers.Default) { runCatching { intake.importBill(xml(s), "5.2.6") } } }.awaitAll()
        assertTrue(two.all { it.isSuccess }, two.mapNotNull { it.exceptionOrNull()?.toString() }.toString()); assertEquals(1, pur.suppliers().size); assertEquals(2, pur.bills().size)
        Unit
    }
}
