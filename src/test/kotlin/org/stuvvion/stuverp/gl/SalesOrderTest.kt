package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.sales.*
import org.stuvvion.stuverp.core.port.output.approval.ApprovalGate
import org.stuvvion.stuverp.core.port.output.sales.SalesOrderRepositoryPort
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.purchasing.*
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import org.stuvvion.stuverp.core.service.sales.*
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class InMemorySalesOrders : SalesOrderRepositoryPort {
    val os = mutableMapOf<UUID, SalesOrder>(); private val refs = mutableSetOf<Pair<UUID, String>>(); private var n = 0L
    override suspend fun nextNumber(tenantId: UUID) = ++n
    override suspend fun insert(o: SalesOrder) { os[o.id] = o }
    override suspend fun order(tenantId: UUID, id: UUID, lock: Boolean) = os[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun orders(tenantId: UUID, status: SoStatus?) = os.values.filter { it.tenantId == tenantId && (status == null || it.status == status) }
    override suspend fun setStatus(tenantId: UUID, id: UUID, status: SoStatus) { os[id] = os[id]!!.copy(status = status) }
    override suspend fun setInvoice(tenantId: UUID, id: UUID, invoiceId: UUID) { os[id] = os[id]!!.copy(invoiceId = invoiceId) }
    override suspend fun addDelivered(orderId: UUID, lineNo: Int, qty: BigDecimal) { os[orderId] = os[orderId]!!.let { o -> o.copy(lines = o.lines.map { if (it.lineNo == lineNo) it.copy(deliveredQty = it.deliveredQty + qty) else it }) } }
    override suspend fun registerDelivery(tenantId: UUID, orderId: UUID, ref: String) = refs.add(orderId to ref)
    override suspend fun committed(tenantId: UUID, exceptOrder: UUID) = os.values.filter { it.tenantId == tenantId && it.id != exceptOrder && it.status in setOf(SoStatus.CONFIRMED, SoStatus.PARTIAL) }
        .flatMap { it.lines }.groupBy { it.itemId }.mapValues { (_, l) -> l.fold(BigDecimal.ZERO) { s, x -> s + x.pending } }
}

class SalesOrderTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID(); private val seller = UUID.randomUUID(); private val keeper = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val access = erpAccess(principal, InMemoryErpGrants(), audit)
    private val today = LocalDate.now(); private val clock = Clock.fixed(today.atTime(15, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
    private val gl = GlService(access, InMemoryGl(), audit, DirectUnitOfWork, clock)
    private val stock = InMemoryInventory(); private val inv = InventoryService(access, stock, audit, DirectUnitOfWork, gl)
    private val arRepo = InMemoryReceivables(); private val ar = ReceivablesService(access, arRepo, gl, audit, DirectUnitOfWork)
    private val purRepo = InMemoryPurchasing(); private val pur = PurchasingService(access, purRepo, inv, gl, audit, DirectUnitOfWork, ApprovalGate.None)
    private val so = SalesOrderService(access, InMemorySalesOrders(), arRepo, ar, stock, inv, ApprovalGate.None, audit, DirectUnitOfWork, clock)
    private fun asUser(u: UUID, role: String = "MEMBER") { principal.principal = AuthenticatedPrincipal(u, tenant, role) }

    @Test fun `IVA por tarifa sobre la suma de bases y descuento por linea`() {
        fun l(n: Int, q: String, p: String, d: String, v: String) = SoLine(n, UUID.randomUUID(), bd(q), bd(p), bd(d), bd(v), BigDecimal.ZERO)
        val o = SalesOrder(UUID.randomUUID(), tenant, 1, UUID.randomUUID(), today, today, SoStatus.QUOTE, owner, null,
            listOf(l(1, "1", "0.10", "0", "15"), l(2, "1", "0.10", "0", "15.00"), l(3, "1", "0.10", "0", "15"), l(4, "2", "50", "10", "0")))
        assertEquals(bd("90.30"), o.subtotal); assertEquals(bd("0.05"), o.tax)       // 0.30 × 15 % = 0.045 → 0.05; línea a línea daría 0.06
    }

    @Test fun `quien vende no entrega, la entrega parcial descuenta stock y el pedido se factura una vez`() = runBlocking {
        gl.seedChart(); access.grant(seller, ErpRole.SALES); access.grant(keeper, ErpRole.WAREHOUSE_MANAGER)
        val w = inv.createWarehouse("W", "w"); val i = inv.createItem("A", "a", "UN", BigDecimal.ZERO); inv.receive(i.id, w.id, bd("5"), bd("4"), today)
        val c = ar.createCustomer("04", "1790012345001", "Cliente", null)
        asUser(seller); val o = so.quote(c.id, today, today.plusDays(5), listOf(NewSoLine(i.id, bd("6"), bd("10"), vatRate = bd("15"))))
        assertThrows(GlConflictException::class.java) { runBlocking { so.invoice(o.id, "1", today) } }
        so.confirm(o.id); assertEquals(0, bd("1").compareTo(so.availability(o.id).single().shortage))
        val line = listOf(DeliveryLine(1, bd("4")))
        assertThrows(GlForbiddenException::class.java) { runBlocking { so.deliver(o.id, "E1", w.id, today, line) } }
        asUser(keeper); assertEquals(SoStatus.PARTIAL, so.deliver(o.id, "E1", w.id, today, line).status); so.deliver(o.id, "E1", w.id, today, line)
        assertEquals(0, bd("1").compareTo(inv.stock().single().quantity))
        assertThrows(GlConflictException::class.java) { runBlocking { so.deliver(o.id, "E2", w.id, today, listOf(DeliveryLine(1, bd("3")))) } }    // solo quedan 2 pendientes
        asUser(seller); val f = so.invoice(o.id, "001-001-000000001", today); assertEquals(f.invoiceId, so.invoice(o.id, "001-001-000000001", today).invoiceId)
        assertEquals(1, arRepo.inv.size); assertEquals(0, bd("69").compareTo(arRepo.inv.values.single().total))
        assertThrows(GlConflictException::class.java) { runBlocking { so.cancel(o.id) } }
        Unit
    }

    @Test fun `no confirma cotizaciones vencidas ni sobre el cupo`() = runBlocking {
        gl.seedChart(); val i = inv.createItem("A", "a", "UN", BigDecimal.ZERO); val c = ar.createCustomer("04", "1790012345001", "Cliente", null, 0, bd("50"))
        val old = so.quote(c.id, today.minusDays(9), today.minusDays(1), listOf(NewSoLine(i.id, bd("1"), bd("1"), vatRate = bd("0"))))
        assertThrows(GlConflictException::class.java) { runBlocking { so.confirm(old.id) } }
        val big = so.quote(c.id, today, today, listOf(NewSoLine(i.id, bd("1"), bd("51"), vatRate = bd("0"))))
        assertThrows(GlConflictException::class.java) { runBlocking { so.confirm(big.id) } }
        Unit
    }

    @Test fun `la reposicion pide una vez al ultimo proveedor y separa lo que no tiene proveedor`() = runBlocking {
        gl.seedChart(); val a = inv.createItem("A", "a", "UN", bd("5")); val b = inv.createItem("B", "b", "UN", bd("3")); inv.createItem("C", "c", "UN", BigDecimal.ZERO)
        val s = pur.createSupplier("1790012345001", "Prov", null); val po = pur.createOrder(s.id, today, listOf(NewPoLine(a.id, bd("1"), bd("2.5"))))
        val rep = ReplenishmentService(access, pur, purRepo, stock, DirectUnitOfWork)
        val r = rep.generate(bd("2"), today)
        assertEquals(b.id, r.withoutSupplier.single().itemId); assertEquals(0, bd("9").compareTo(r.orders.single().lines.single().quantity)); assertEquals(0, bd("2.5").compareTo(r.orders.single().lines.single().unitCost))
        assertTrue(rep.generate(bd("2"), today).orders.isEmpty()); assertNotEquals(po.id, r.orders.single().id)
        assertThrows(GlValidationException::class.java) { runBlocking { rep.suggest(bd("0.5")) } }
        Unit
    }
}
