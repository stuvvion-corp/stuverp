package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.manufacturing.*
import org.stuvvion.stuverp.core.port.output.approval.ApprovalGate
import org.stuvvion.stuverp.core.port.output.manufacturing.ManufacturingRepositoryPort
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.importing.*
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.manufacturing.ManufacturingService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class InMemoryManufacturing : ManufacturingRepositoryPort {
    val bs = mutableMapOf<UUID, MfgBom>(); val os = mutableMapOf<UUID, MfgOrder>(); val rs = mutableListOf<MfgReport>(); private var n = 0L
    override suspend fun insertBom(b: MfgBom) = if (bs.values.any { it.tenantId == b.tenantId && it.name == b.name }) false else { bs[b.id] = b; true }
    override suspend fun bom(tenantId: UUID, id: UUID) = bs[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun boms(tenantId: UUID) = bs.values.filter { it.tenantId == tenantId }
    override suspend fun setBomActive(tenantId: UUID, id: UUID, active: Boolean) = bom(tenantId, id)?.let { bs[id] = it.copy(active = active); true } ?: false
    override suspend fun nextNumber(tenantId: UUID) = ++n
    override suspend fun insertOrder(o: MfgOrder) { os[o.id] = o }
    override suspend fun order(tenantId: UUID, id: UUID, lock: Boolean) = os[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun orders(tenantId: UUID, status: MfgStatus?) = os.values.filter { it.tenantId == tenantId && (status == null || it.status == status) }
    override suspend fun setStatus(tenantId: UUID, id: UUID, status: MfgStatus) { os[id] = os[id]!!.copy(status = status) }
    override suspend fun addProduced(tenantId: UUID, id: UUID, qty: BigDecimal, consumed: Map<UUID, BigDecimal>) {
        os[id] = os[id]!!.let { o -> o.copy(produced = o.produced + qty, lines = o.lines.map { it.copy(consumed = it.consumed + (consumed[it.itemId] ?: BigDecimal.ZERO)) }) }
    }
    override suspend fun report(tenantId: UUID, orderId: UUID, ref: String) = rs.firstOrNull { it.tenantId == tenantId && it.orderId == orderId && it.ref == ref }
    override suspend fun insertReport(r: MfgReport) { rs += r }
    override suspend fun reports(tenantId: UUID, orderId: UUID) = rs.filter { it.orderId == orderId }
}

class ManufacturingTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val access = erpAccess(principal, InMemoryErpGrants(), audit)
    private val today = LocalDate.now(); private val clock = Clock.fixed(today.atTime(15, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
    private val gl = GlService(access, InMemoryGl(), audit, DirectUnitOfWork, clock)
    private val stock = InMemoryInventory(); private val inv = InventoryService(access, stock, audit, DirectUnitOfWork, gl)
    private val mfg = ManufacturingService(access, InMemoryManufacturing(), stock, inv, audit, DirectUnitOfWork, clock)
    private val ar = ReceivablesService(access, InMemoryReceivables(), gl, audit, DirectUnitOfWork)
    private val bulk = BulkImportService(ar, PurchasingService(access, InMemoryPurchasing(), inv, gl, audit, DirectUnitOfWork, ApprovalGate.None), inv, gl, clock)
    private suspend fun balance(code: String) = gl.trialBalance(null, today).rows.firstOrNull { it.code == code }?.let { it.debit - it.credit } ?: BigDecimal.ZERO

    @Test fun `los consumos parciales suman exactamente lo requerido`() {
        val total = (0 until 7).fold(BigDecimal.ZERO) { s, i -> s + MfgRules.consumption(bd("10.000"), bd("7"), bd("$i"), bd("${i + 1}")) }
        assertEquals(0, bd("10").compareTo(total))
        val b = MfgBom(UUID.randomUUID(), tenant, "R", UUID.randomUUID(), bd("3"), true, emptyList())
        assertEquals(bd("0.367"), MfgRules.required(b, MfgBomLine(UUID.randomUUID(), bd("1"), bd("10")), bd("1")))   // 1/3 + 10 % hacia arriba
    }

    @Test fun `producir consume insumos, entra a costo real y el mayor cuadra con el kardex`() = runBlocking {
        gl.seedChart(); val w = inv.createWarehouse("W", "w")
        val flour = inv.createItem("HAR", "Harina", "KG", BigDecimal.ZERO); val bread = inv.createItem("PAN", "Pan", "UN", BigDecimal.ZERO)
        inv.receive(flour.id, w.id, bd("10"), bd("3.3333"), today)
        val b = mfg.createBom("Pan", bread.id, bd("1"), listOf(MfgBomLine(flour.id, bd("1"), BigDecimal.ZERO)))
        val o = mfg.plan(b.id, bd("12"), today); assertEquals(0, bd("2").compareTo(mfg.materials(o.id).single().shortage))
        assertThrows(GlConflictException::class.java) { runBlocking { mfg.report(o.id, "R1", w.id, bd("1"), today) } }     // sin liberar
        mfg.release(o.id)
        assertThrows(GlValidationException::class.java) { runBlocking { mfg.report(o.id, "R1", w.id, bd("7"), today, bd("5")) } }            // conversión sin cuenta
        assertThrows(GlValidationException::class.java) { runBlocking { mfg.report(o.id, "R9", w.id, bd("1"), today, bd("5"), "9.9.9") } }     // cuenta inexistente
        Unit
    }

    @Test fun `reportar dos veces la misma referencia no duplica y se respeta lo planificado`() = runBlocking {
        gl.seedChart(); val w = inv.createWarehouse("W", "w")
        val a = inv.createItem("A", "a", "KG", BigDecimal.ZERO); val f = inv.createItem("F", "f", "UN", BigDecimal.ZERO)
        inv.receive(a.id, w.id, bd("10"), bd("3.3333"), today)
        val o = mfg.plan(mfg.createBom("F", f.id, bd("1"), listOf(MfgBomLine(a.id, bd("1"), BigDecimal.ZERO))).id, bd("8"), today); mfg.release(o.id)
        val r = mfg.report(o.id, "R1", w.id, bd("7"), today, bd("5"), "5.2.1"); assertEquals(r, mfg.report(o.id, "R1", w.id, bd("7"), today, bd("5"), "5.2.1"))
        assertEquals(bd("23.33"), r.materialCost); assertEquals(bd("4.0471"), r.unitCost)
        assertEquals(0, inv.valuation().totalValue.compareTo(balance("1.1.4.01"))); assertEquals(0, bd("-5").compareTo(balance("5.2.1")))
        assertThrows(GlConflictException::class.java) { runBlocking { mfg.report(o.id, "R2", w.id, bd("2"), today) } }
        assertThrows(GlConflictException::class.java) { runBlocking { mfg.cancel(o.id) } }
        mfg.report(o.id, "R2", w.id, bd("1"), today); assertEquals(MfgStatus.DONE, mfg.order(o.id).status)
        assertTrue(gl.trialBalance(null, today).balanced)
    }

    @Test fun `un contador no produce y otra organizacion no ve la orden`() = runBlocking {
        val a = inv.createItem("A", "a", "KG", BigDecimal.ZERO); val f = inv.createItem("F", "f", "UN", BigDecimal.ZERO)
        val b = mfg.createBom("F", f.id, bd("1"), listOf(MfgBomLine(a.id, bd("1"), BigDecimal.ZERO))); val o = mfg.plan(b.id, bd("1"), today)
        assertThrows(GlValidationException::class.java) { runBlocking { mfg.createBom("X", f.id, bd("1"), listOf(MfgBomLine(f.id, bd("1"), BigDecimal.ZERO))) } }
        val u = UUID.randomUUID(); access.grant(u, ErpRole.ACCOUNTANT); principal.principal = AuthenticatedPrincipal(u, tenant, "MEMBER")
        assertThrows(GlForbiddenException::class.java) { runBlocking { mfg.plan(b.id, bd("1"), today) } }
        principal.principal = AuthenticatedPrincipal(owner, UUID.randomUUID(), "OWNER")
        assertThrows(GlNotFoundException::class.java) { runBlocking { mfg.release(o.id) } }
        Unit
    }

    @Test fun `la carga masiva informa por fila, no duplica al reintentar y el saldo inicial va a patrimonio`() = runBlocking {
        gl.seedChart(); inv.createWarehouse("B1", "Bodega")
        val items = "SKU,Nombre,Unidad,Stock_Mínimo\nA1,\"Tornillo, 3 mm\",UN,5\nA2,Tuerca,UN,x\n"
        val first = bulk.import(BulkType.ITEMS, items); assertEquals(1, first.imported); assertEquals(3, first.issues.single().row); assertEquals("Tornillo, 3 mm", inv.items().single().name)
        assertEquals(1, bulk.import(BulkType.ITEMS, items).alreadyExisting)
        assertThrows(GlValidationException::class.java) { runBlocking { bulk.import(BulkType.ITEMS, "sku,nombre\nA,b") } }
        val open = "sku,bodega,cantidad,costo_unitario\na1,b1,10,2.5\nzz,b1,1,1"
        assertThrows(GlValidationException::class.java) { runBlocking { bulk.import(BulkType.OPENING_STOCK, open) } }       // exige contrapartida
        bulk.import(BulkType.OPENING_STOCK, open, today, "3.3").let { assertEquals(1, it.imported); assertEquals(1, it.failed) }
        assertEquals(1, bulk.import(BulkType.OPENING_STOCK, open, today, "3.3").alreadyExisting)
        assertEquals(0, bd("25").compareTo(balance("1.1.4.01"))); assertEquals(0, bd("-25").compareTo(balance("3.3")))
        assertEquals(1, bulk.import(BulkType.CUSTOMERS, "tipo_id,identificacion,nombre,email\n04,1790012345001,Cliente SA,").imported)
    }
}
