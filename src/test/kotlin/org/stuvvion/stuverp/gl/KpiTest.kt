package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.service.analytics.AnalyticsService
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.gl.PostEntryCommand
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class KpiTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val grants = InMemoryErpGrants(); private val access = erpAccess(principal, grants, audit)
    private val glRepo = InMemoryGl()
    private val gl = GlService(access, glRepo, audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val inv = InventoryService(access, InMemoryInventory(), audit, DirectUnitOfWork, gl)
    private val kpi = AnalyticsService(gl, inv)
    private val d = LocalDate.of(2026, 12, 10)

    private suspend fun id(code: String) = glRepo.accountByCode(tenant, code)!!.id

    @Test fun `kpis financieros desde el mayor con razones nulas cuando no hay denominador`() = runBlocking {
        gl.seedChart()
        assertNull(kpi.financial(d, d).currentRatio)                                                      // sin datos: no se inventa
        gl.post(PostEntryCommand(d, "aporte", listOf(JournalLine(id("1.1.1.02"), bd("1000"), BigDecimal.ZERO), JournalLine(id("3.1"), BigDecimal.ZERO, bd("1000")))))
        val item = inv.createItem("A", "a", "UN", BigDecimal.ZERO); val w = inv.createWarehouse("W", "w")
        inv.receive(item.id, w.id, bd("10"), bd("20"), d)                                                  // inventario 200 / proveedores 200
        gl.post(PostEntryCommand(d, "venta", listOf(JournalLine(id("1.1.1.01"), bd("500"), BigDecimal.ZERO), JournalLine(id("4.1"), BigDecimal.ZERO, bd("500")))))
        inv.issue(item.id, w.id, bd("5"), d)                                                               // costo 100
        gl.post(PostEntryCommand(d, "sueldos", listOf(JournalLine(id("5.2.1"), bd("50"), BigDecimal.ZERO), JournalLine(id("1.1.1.02"), BigDecimal.ZERO, bd("50")))))
        val k = kpi.financial(LocalDate.of(2026, 12, 1), d)
        assertTrue(k.balanced)
        assertEquals(0, bd("500").compareTo(k.revenue)); assertEquals(0, bd("100").compareTo(k.costOfSales)); assertEquals(0, bd("400").compareTo(k.grossProfit))
        assertEquals(0, bd("350").compareTo(k.netIncome)); assertEquals(0, bd("0.8").compareTo(k.grossMargin)); assertEquals(0, bd("0.7").compareTo(k.netMargin))
        assertEquals(0, bd("100").compareTo(k.inventory))                                                   // 200 - 100
        assertEquals(0, bd("1550").compareTo(k.currentAssets))                                              // 950 banco + 500 caja + 100 inv
        assertEquals(0, bd("200").compareTo(k.currentLiabilities)); assertEquals(0, bd("1350").compareTo(k.workingCapital))
        assertEquals(0, bd("7.75").compareTo(k.currentRatio)); assertEquals(0, bd("1.0").compareTo(k.inventoryTurnover))   // cogs 100 / inv 100
        Unit
    }

    @Test fun `kpis de inventario y permisos por modulo`() = runBlocking {
        gl.seedChart(); val w = inv.createWarehouse("W", "w")
        val a = inv.createItem("A", "a", "UN", bd("20")); val b = inv.createItem("B", "b", "UN", BigDecimal.ZERO)
        inv.receive(a.id, w.id, bd("10"), bd("2"), d); inv.receive(b.id, w.id, bd("1"), bd("100"), d)
        val k = kpi.inventory()
        assertEquals(0, bd("120").compareTo(k.totalValue)); assertEquals(listOf("A@W"), k.lowStock); assertEquals("B", k.topItemsByValue.first().first)
        val bob = UUID.randomUUID(); access.grant(bob, org.stuvvion.stuverp.core.model.erp.ErpRole.ACCOUNTANT)
        principal.principal = AuthenticatedPrincipal(bob, tenant, "MEMBER")
        assertNotNull(kpi.financial(d, d))
        assertThrows(GlForbiddenException::class.java) { runBlocking { kpi.inventory() } }               // el contador no ve bodega
        Unit
    }
}
