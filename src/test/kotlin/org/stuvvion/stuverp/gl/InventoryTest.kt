package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.inventory.*
import org.stuvvion.stuverp.core.port.output.inventory.InventoryRepositoryPort
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

class InMemoryInventory : InventoryRepositoryPort {
    val whs = mutableListOf<InvWarehouse>(); val items = mutableListOf<InvItem>(); val stocks = mutableMapOf<Pair<UUID, UUID>, StockRow>(); val movs = mutableListOf<InvMovement>(); private var n = 0L
    override suspend fun insertWarehouse(w: InvWarehouse) = if (whs.any { it.tenantId == w.tenantId && it.code == w.code }) false else { whs += w; true }
    override suspend fun warehouses(tenantId: UUID) = whs.filter { it.tenantId == tenantId }
    override suspend fun warehouse(tenantId: UUID, id: UUID) = whs.firstOrNull { it.tenantId == tenantId && it.id == id }
    override suspend fun insertItem(i: InvItem) = if (items.any { it.tenantId == i.tenantId && it.sku == i.sku }) false else { items += i; true }
    override suspend fun items(tenantId: UUID, includeInactive: Boolean) = items.filter { it.tenantId == tenantId && (includeInactive || it.active) }
    override suspend fun item(tenantId: UUID, id: UUID) = items.firstOrNull { it.tenantId == tenantId && it.id == id }
    override suspend fun lockStock(tenantId: UUID, itemId: UUID, warehouseId: UUID) = stocks.getOrPut(itemId to warehouseId) { StockRow(itemId, warehouseId, InvRules.ZERO3, BigDecimal.ZERO.setScale(4)) }
    override suspend fun saveStock(tenantId: UUID, row: StockRow) { stocks[row.itemId to row.warehouseId] = row }
    override suspend fun stock(tenantId: UUID, itemId: UUID?, warehouseId: UUID?) = stocks.values.filter { r -> items.any { it.id == r.itemId && it.tenantId == tenantId } && (itemId == null || r.itemId == itemId) && (warehouseId == null || r.warehouseId == warehouseId) }
    override suspend fun nextMovementNumber(tenantId: UUID) = ++n
    override suspend fun insertMovement(m: InvMovement) { movs += m }
    override suspend fun movementBySource(tenantId: UUID, source: String, sourceRef: String) = movs.firstOrNull { it.tenantId == tenantId && it.source == source && it.sourceRef == sourceRef }
    override suspend fun kardex(tenantId: UUID, itemId: UUID, warehouseId: UUID?, from: LocalDate, to: LocalDate, limit: Int) =
        movs.filter { it.tenantId == tenantId && it.itemId == itemId && (warehouseId == null || it.warehouseId == warehouseId) && it.date in from..to }.sortedBy { it.number }
}

class InventoryTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val user = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(user, tenant, "OWNER"))
    private val repo = InMemoryInventory(); private val audit = InMemoryAudit()
    private val access = erpAccess(principal, InMemoryErpGrants(), audit)
    private val glRepo = InMemoryGl()
    private val gl = org.stuvvion.stuverp.core.service.gl.GlService(access, glRepo, audit, DirectUnitOfWork, java.time.Clock.fixed(java.time.Instant.parse("2026-12-22T15:00:00Z"), java.time.ZoneOffset.UTC))
    private val inv = InventoryService(access, repo, audit, DirectUnitOfWork, gl)

    @Test fun `sin plan de cuentas el kardex funciona sin asientos`() = runBlocking {
        val w = inv.createWarehouse("A", "Principal"); val i = inv.createItem("X1", "x", "UN", BigDecimal.ZERO)
        inv.receive(i.id, w.id, bd("10"), bd("5"), LocalDate.of(2026, 12, 10), sourceRef = "r0")
        assertTrue(glRepo.entries.isEmpty()); assertEquals(1, repo.movs.size)
        Unit
    }

    @Test fun `con plan de cuentas cada movimiento genera su asiento y el auxiliar cuadra con el mayor`() = runBlocking {
        gl.seedChart()
        val w = inv.createWarehouse("A", "Principal"); val i = inv.createItem("X1", "x", "UN", BigDecimal.ZERO); val d = LocalDate.of(2026, 12, 10)
        inv.receive(i.id, w.id, bd("10"), bd("7"), d, sourceRef = "r1")      // Dr inventario 70 / Cr proveedores
        inv.receive(i.id, w.id, bd("10"), bd("7"), d, sourceRef = "r1")      // idempotente: no duplica kardex ni asiento
        inv.issue(i.id, w.id, bd("4"), d, sourceRef = "i1")                  // Dr costo 28 / Cr inventario
        inv.adjustToCount(i.id, w.id, bd("5"), d, "conteo")                  // faltante 1 => Dr 5.2.6 7 / Cr inventario
        assertEquals(3, glRepo.entries.size)
        val tb = gl.trialBalance(null, d); assertTrue(tb.balanced)
        fun bal(code: String) = tb.rows.first { it.code == code }.let { it.debit - it.credit }
        assertEquals(0, bd("35").compareTo(bal("1.1.4.01")))
        assertEquals(0, bd("28").compareTo(bal("5.1")))
        assertEquals(0, bd("7").compareTo(bal("5.2.6")))
        assertEquals(0, bd("-70").compareTo(bal("2.1.1.01")))
        assertEquals(0, inv.valuation().totalValue.compareTo(bal("1.1.4.01")))
        Unit
    }

    @Test fun `un bodeguero sin GL_WRITE puede mover inventario y se contabiliza igual`() = runBlocking {
        val grants = InMemoryErpGrants(); val ac = erpAccess(principal, grants, audit)
        val g = org.stuvvion.stuverp.core.service.gl.GlService(ac, glRepo, audit, DirectUnitOfWork, java.time.Clock.fixed(java.time.Instant.parse("2026-12-22T15:00:00Z"), java.time.ZoneOffset.UTC))
        val iv = InventoryService(ac, repo, audit, DirectUnitOfWork, g)
        g.seedChart(); val w = iv.createWarehouse("B", "Sec"); val i = iv.createItem("Y1", "y", "UN", BigDecimal.ZERO)
        val bob = UUID.randomUUID(); ac.grant(bob, org.stuvvion.stuverp.core.model.erp.ErpRole.WAREHOUSE_MANAGER)
        principal.principal = AuthenticatedPrincipal(bob, tenant, "MEMBER")
        iv.receive(i.id, w.id, bd("2"), bd("3"), LocalDate.of(2026, 12, 10), sourceRef = "b1")
        assertEquals(1, glRepo.entries.size)
        assertThrows(GlForbiddenException::class.java) { runBlocking { g.accounts() } }
        Unit
    }
    private val d = LocalDate.of(2026, 12, 10)

    @Test fun `el costo promedio ponderado se recalcula en cada entrada y la salida usa el promedio`() {
        var s = StockRow(UUID.randomUUID(), UUID.randomUUID(), InvRules.ZERO3, BigDecimal.ZERO.setScale(4))
        s = InvRules.receipt(s, bd("10"), bd("2.00")); assertEquals(bd("2.0000"), s.avgCost)
        s = InvRules.receipt(s, bd("10"), bd("4.00")); assertEquals(bd("3.0000"), s.avgCost); assertEquals(bd("20.000"), s.quantity)
        val (after, cost) = InvRules.issue(s, bd("5")); assertEquals(bd("3.0000"), cost); assertEquals(bd("15.000"), after.quantity); assertEquals(bd("3.0000"), after.avgCost)
        assertEquals(bd("45.00"), after.value)
        assertThrows(GlConflictException::class.java) { InvRules.issue(after, bd("15.001")) }
        val (empty, _) = InvRules.issue(after, bd("15")); assertEquals(bd("0.0000"), empty.avgCost)
        assertEquals(bd("3.3333"), InvRules.receipt(StockRow(s.itemId, s.warehouseId, bd("2"), bd("3")), bd("1"), bd("4")).avgCost) // (2*3+1*4)/3
    }

    @Test fun `cantidades y costos invalidos se rechazan`() {
        listOf("0", "-1", "1.0001", "1000000000").forEach { assertThrows(GlValidationException::class.java, { InvRules.requireQty(bd(it)) }, it) }
        listOf("-0.01", "1.00001").forEach { assertThrows(GlValidationException::class.java, { InvRules.requireCost(bd(it)) }, it) }
    }

    private suspend fun setup(): Triple<InvItem, InvWarehouse, InvWarehouse> =
        Triple(inv.createItem("sku-1", "Resma A4", "u", bd("5")), inv.createWarehouse("main", "Principal"), inv.createWarehouse("sur", "Sucursal Sur"))

    @Test fun `entradas, salidas, kardex y valoracion con costo promedio`() = runBlocking {
        val (i, w, _) = setup()
        inv.receive(i.id, w.id, bd("10"), bd("2.00"), d); inv.receive(i.id, w.id, bd("10"), bd("4.00"), d)
        val out = inv.issue(i.id, w.id, bd("5"), d, "Venta 1")
        assertEquals(bd("-5.000"), out.quantity); assertEquals(bd("3.0000"), out.unitCost); assertEquals(bd("-15.00"), out.totalCost)
        val v = inv.valuation(); assertEquals(bd("45.00"), v.totalValue); assertEquals(bd("15.000"), v.lines.single().quantity)
        assertEquals(listOf(1L, 2L, 3L), inv.kardex(i.id, w.id, d, d).map { it.number })
        assertThrows(GlConflictException::class.java) { runBlocking { inv.issue(i.id, w.id, bd("15.001"), d) } }
        assertEquals(bd("15.000"), inv.stock(i.id, w.id).single().quantity) // la salida rechazada no altera nada
    }

    @Test fun `el traslado conserva cantidad y valor total entre bodegas`() = runBlocking {
        val (i, a, b) = setup()
        inv.receive(i.id, a.id, bd("10"), bd("3.00"), d); inv.receive(i.id, a.id, bd("10"), bd("5.00"), d) // promedio 4
        val (o, n) = inv.transfer(i.id, a.id, b.id, bd("8"), d, "T1", "TR-1")
        assertEquals(o.unitCost, n.unitCost); assertEquals(o.transferId, n.transferId); assertEquals(o.totalCost.negate(), n.totalCost)
        assertEquals(bd("12.000"), inv.stock(i.id, a.id).single().quantity); assertEquals(bd("8.000"), inv.stock(i.id, b.id).single().quantity)
        assertEquals(bd("80.00"), inv.valuation().totalValue) // 20 * 4 sin pérdida
        assertEquals(o.id, inv.transfer(i.id, a.id, b.id, bd("8"), d, "T1", "TR-1").first.id) // idempotente
        assertEquals(bd("12.000"), inv.stock(i.id, a.id).single().quantity)
        assertThrows(GlValidationException::class.java) { runBlocking { inv.transfer(i.id, a.id, a.id, bd("1"), d) } }
        assertThrows(GlConflictException::class.java) { runBlocking { inv.transfer(i.id, b.id, a.id, bd("9"), d) } }
        Unit
    }

    @Test fun `ajuste por conteo fisico genera entrada o salida y exige costo si el stock es cero`() = runBlocking {
        val (i, w, _) = setup()
        assertThrows(GlValidationException::class.java) { runBlocking { inv.adjustToCount(i.id, w.id, bd("3"), d, "conteo inicial") } }
        inv.adjustToCount(i.id, w.id, bd("3"), d, "conteo inicial", bd("2.50"))
        assertEquals(MovementType.ADJUST_OUT, inv.adjustToCount(i.id, w.id, bd("1"), d, "merma")!!.type)
        assertEquals(MovementType.ADJUST_IN, inv.adjustToCount(i.id, w.id, bd("4"), d, "sobrante")!!.type)
        assertNull(inv.adjustToCount(i.id, w.id, bd("4"), d, "sin diferencia"))
        assertEquals(bd("4.000"), inv.stock(i.id, w.id).single().quantity)
        assertThrows(GlValidationException::class.java) { runBlocking { inv.adjustToCount(i.id, w.id, bd("1"), d, " ") } }
        Unit
    }

    @Test fun `alerta de stock bajo el minimo`() = runBlocking {
        val (i, w, _) = setup()
        inv.receive(i.id, w.id, bd("6"), bd("1"), d); assertTrue(inv.lowStock().isEmpty())
        inv.issue(i.id, w.id, bd("2"), d); assertEquals(1, inv.lowStock().size) // 4 < minimo 5
    }

    @Test fun `catalogos validan unicidad y formato`() = runBlocking {
        setup()
        assertThrows(GlConflictException::class.java) { runBlocking { inv.createItem("SKU-1", "dup", "u", bd("0")) } }
        assertThrows(GlConflictException::class.java) { runBlocking { inv.createWarehouse("MAIN", "dup") } }
        assertThrows(GlValidationException::class.java) { runBlocking { inv.createItem("bad sku!", "x", "u", bd("0")) } }
        assertThrows(GlValidationException::class.java) { runBlocking { inv.createWarehouse("a b", "x") } }
        Unit
    }

    @Test fun `solo OWNER, aislamiento por tenant y auditoria`() = runBlocking {
        val (i, w, _) = setup(); inv.receive(i.id, w.id, bd("1"), bd("1"), d)
        assertTrue(audit.events.any { it.action == "INV_RECEIPT" })
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
        assertThrows(GlForbiddenException::class.java) { runBlocking { inv.warehouses() } }
        principal.principal = AuthenticatedPrincipal(user, UUID.randomUUID(), "OWNER")
        assertThrows(GlNotFoundException::class.java) { runBlocking { inv.receive(i.id, w.id, bd("1"), bd("1"), d) } }
        assertTrue(inv.stock().isEmpty())
    }
}
