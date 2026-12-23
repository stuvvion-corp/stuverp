package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.budget.BudgetLine
import org.stuvvion.stuverp.core.model.budget.BudgetStatus
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.port.output.budget.BudgetRepositoryPort
import org.stuvvion.stuverp.core.model.budget.Budget
import org.stuvvion.stuverp.core.service.budget.BudgetService
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID

class InMemoryBudgets : BudgetRepositoryPort {
    val b = mutableMapOf<UUID, Budget>(); val l = mutableMapOf<UUID, List<BudgetLine>>()
    override suspend fun insert(b: Budget) = if (this.b.values.any { it.tenantId == b.tenantId && it.year == b.year && it.name == b.name }) false else { this.b[b.id] = b; true }
    override suspend fun budget(tenantId: UUID, id: UUID, lock: Boolean) = b[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun budgets(tenantId: UUID, year: Int?) = b.values.filter { it.tenantId == tenantId && (year == null || it.year == year) }
    override suspend fun replaceLines(budgetId: UUID, lines: List<BudgetLine>) { l[budgetId] = lines }
    override suspend fun lines(budgetId: UUID) = l[budgetId] ?: emptyList()
    override suspend fun approve(tenantId: UUID, id: UUID, approvedBy: UUID) { b[id] = b[id]!!.copy(status = BudgetStatus.APPROVED, approvedBy = approvedBy) }
}

class BudgetTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID(); private val ana = UUID.randomUUID(); private val bob = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val grants = InMemoryErpGrants(); private val access = erpAccess(principal, grants, audit)
    private val gl = GlService(access, InMemoryGl(), audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val inv = InventoryService(access, InMemoryInventory(), audit, DirectUnitOfWork, gl)
    private val pur = PurchasingService(access, InMemoryPurchasing(), inv, gl, audit, DirectUnitOfWork, org.stuvvion.stuverp.core.port.output.approval.ApprovalGate.None)
    private val ar = ReceivablesService(access, InMemoryReceivables(), gl, audit, DirectUnitOfWork)
    private val bud = BudgetService(access, InMemoryBudgets(), gl, ar, pur, audit, DirectUnitOfWork)
    private fun asUser(u: UUID) { principal.principal = AuthenticatedPrincipal(u, tenant, "MEMBER") }
    private fun asOwner() { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }

    @Test fun `ejecucion presupuestaria compara el mayor real con el presupuesto acumulado`() = runBlocking {
        gl.seedChart()
        val b = bud.create("Presupuesto 2026", 2026, (1..12).flatMap { m -> listOf(BudgetLine("4.1", m, bd("1000")), BudgetLine("5.2.6", m, bd("400"))) })
        gl.postAutomatic(LocalDate.of(2026, 1, 15), "venta", "T", "v1", listOf("1.1.1.02" to (bd("1500") to BigDecimal.ZERO), "4.1" to (BigDecimal.ZERO to bd("1500"))))
        gl.postAutomatic(LocalDate.of(2026, 2, 10), "gasto", "T", "g1", listOf("5.2.6" to (bd("900") to BigDecimal.ZERO), "1.1.1.02" to (BigDecimal.ZERO to bd("900"))))
        gl.postAutomatic(LocalDate.of(2026, 3, 10), "fuera del corte", "T", "g2", listOf("5.2.6" to (bd("5000") to BigDecimal.ZERO), "1.1.1.02" to (BigDecimal.ZERO to bd("5000"))))
        val e = bud.execution(b.id, 2)
        val sales = e.rows.single { it.code == "4.1" }; val exp = e.rows.single { it.code == "5.2.6" }
        assertEquals(0, bd("2000").compareTo(sales.budget)); assertEquals(0, bd("1500").compareTo(sales.actual)); assertEquals(0, bd("-500").compareTo(sales.variance)); assertFalse(sales.favorable)
        assertEquals(0, bd("0.7500").compareTo(sales.executionPct!!))
        assertEquals(0, bd("800").compareTo(exp.budget)); assertEquals(0, bd("900").compareTo(exp.actual)); assertFalse(exp.favorable)   // gasto > presupuesto
        assertEquals(0, bd("1500").compareTo(e.actualRevenue)); assertEquals(0, bd("900").compareTo(e.actualExpense))                   // el gasto de marzo queda fuera
        Unit
    }

    @Test fun `el presupuesto se aprueba por otra persona y luego queda congelado`() = runBlocking {
        gl.seedChart(); access.grant(ana, ErpRole.FINANCE_CONTROLLER); access.grant(bob, ErpRole.ACCOUNTANT)
        asUser(bob); val b = bud.create("P", 2026, listOf(BudgetLine("4.1", 1, bd("10"))))
        assertThrows(GlForbiddenException::class.java) { runBlocking { bud.approve(b.id) } }                         // contador no tiene BUD_APPROVE
        asUser(ana); val ap = bud.approve(b.id); assertEquals(BudgetStatus.APPROVED, ap.status)
        assertThrows(GlConflictException::class.java) { runBlocking { bud.updateLines(b.id, listOf(BudgetLine("4.1", 1, bd("99")))) } }
        asUser(ana); val c = bud.create("Q", 2026, listOf(BudgetLine("4.1", 1, bd("10"))))
        assertThrows(GlForbiddenException::class.java) { runBlocking { bud.approve(c.id) } }                          // creador ≠ aprobador
        asOwner(); Unit
    }

    @Test fun `se valida cuenta, mes, monto y duplicados`() = runBlocking {
        gl.seedChart()
        fun bad(l: List<BudgetLine>) = assertThrows(GlValidationException::class.java) { runBlocking { bud.create("X${l.hashCode()}", 2026, l) } }
        bad(listOf(BudgetLine("9.9.9", 1, bd("1")))); bad(listOf(BudgetLine("1.1.1.02", 1, bd("1")))); bad(listOf(BudgetLine("4.1", 13, bd("1"))))
        bad(listOf(BudgetLine("4.1", 1, bd("-1")))); bad(listOf(BudgetLine("4.1", 1, bd("1.005")))); bad(listOf(BudgetLine("4.1", 1, bd("1")), BudgetLine("4.1", 1, bd("2")))); bad(emptyList())
        bud.create("Dup", 2026, listOf(BudgetLine("4.1", 1, bd("1"))))
        assertThrows(GlConflictException::class.java) { runBlocking { bud.create("Dup", 2026, listOf(BudgetLine("4.1", 1, bd("1")))) } }
        Unit
    }

    @Test fun `el flujo de caja proyecta por vencimiento y lleva lo vencido al primer mes`() = runBlocking {
        gl.seedChart()
        gl.postAutomatic(LocalDate.of(2026, 11, 30), "capital", "T", "cap", listOf("1.1.1.02" to (bd("1000") to BigDecimal.ZERO), "4.3" to (BigDecimal.ZERO to bd("1000"))))
        val c = ar.createCustomer("05", validCedula("171003406"), "Cliente", null, 30)
        ar.registerInvoice(c.id, "001-001-000000001", LocalDate.of(2026, 12, 1), bd("100"), BigDecimal.ZERO)          // vence 2026-12-31
        ar.registerInvoice(c.id, "001-001-000000002", LocalDate.of(2026, 10, 1), bd("50"), BigDecimal.ZERO)           // vencida (31-oct)
        val s = pur.createSupplier("1790012345001", "Prov", null, 30)
        pur.registerBill(s.id, null, "F-1", LocalDate.of(2027, 1, 5), bd("300"), BigDecimal.ZERO, "5.2.6")             // vence 2027-02-04
        val cf = bud.cashFlow(YearMonth.of(2026, 12), 3)
        assertEquals(0, bd("1000").compareTo(cf.openingCash))
        val m = cf.months
        assertEquals(0, bd("150").compareTo(m[0].inflows)); assertEquals(0, bd("1150").compareTo(m[0].closing))      // 100 de dic + 50 vencida
        assertEquals(0, BigDecimal.ZERO.compareTo(m[1].inflows)); assertEquals(0, bd("300").compareTo(m[2].outflows)); assertEquals(0, bd("850").compareTo(m[2].closing))
        assertEquals(0, bd("50").compareTo(cf.overdueReceivables)); assertTrue(cf.disclaimer.contains("parcial"))
        assertThrows(GlValidationException::class.java) { runBlocking { bud.cashFlow(YearMonth.of(2026, 12), 25) } }
        Unit
    }

    @Test fun `sin permiso presupuestario no se lee ni se escribe`() = runBlocking {
        gl.seedChart(); access.grant(ana, ErpRole.WAREHOUSE_MANAGER); asUser(ana)
        assertThrows(GlForbiddenException::class.java) { runBlocking { bud.budgets() } }
        assertThrows(GlForbiddenException::class.java) { runBlocking { bud.create("Z", 2026, listOf(BudgetLine("4.1", 1, bd("1")))) } }
        asOwner(); Unit
    }

    @Test fun `myAccess devuelve los permisos efectivos y nada sin rol`() = runBlocking {
        assertTrue(access.myAccess().owner); assertTrue(access.myAccess().permissions.contains("BUD_APPROVE"))
        access.grant(ana, ErpRole.ACCOUNTANT); asUser(ana)
        val m = access.myAccess(); assertFalse(m.owner); assertEquals(listOf("ACCOUNTANT"), m.roles); assertTrue("BUD_WRITE" in m.permissions); assertFalse("BUD_APPROVE" in m.permissions)
        asUser(bob); assertTrue(access.myAccess().permissions.isEmpty())
        asOwner(); Unit
    }
}
