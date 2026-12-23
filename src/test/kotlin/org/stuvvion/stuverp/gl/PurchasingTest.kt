package org.stuvvion.stuverp.gl

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.purchasing.*
import org.stuvvion.stuverp.core.port.output.purchasing.PurchasingRepositoryPort
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.purchasing.*
import org.stuvvion.stuverp.hr.DirectUnitOfWork
import org.stuvvion.stuverp.hr.FakePrincipal
import org.stuvvion.stuverp.hr.InMemoryAudit
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class InMemoryPurchasing : PurchasingRepositoryPort {
    val sups = mutableListOf<Supplier>(); val pos = mutableMapOf<UUID, PurchaseOrder>(); val receipts = mutableSetOf<Triple<UUID, UUID, String>>()
    val billsM = mutableMapOf<UUID, SupplierBill>(); val pays = mutableListOf<SupplierPayment>(); private var n = 0L
    override suspend fun insertSupplier(s: Supplier) = if (sups.any { it.tenantId == s.tenantId && it.ruc == s.ruc }) false else { sups += s; true }
    override suspend fun suppliers(tenantId: UUID) = sups.filter { it.tenantId == tenantId }
    override suspend fun supplier(tenantId: UUID, id: UUID) = sups.firstOrNull { it.tenantId == tenantId && it.id == id }
    override suspend fun nextOrderNumber(tenantId: UUID) = ++n
    override suspend fun insertOrder(po: PurchaseOrder) { pos[po.id] = po }
    override suspend fun order(tenantId: UUID, id: UUID, lock: Boolean) = pos[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun orders(tenantId: UUID, status: PoStatus?) = pos.values.filter { it.tenantId == tenantId && (status == null || it.status == status) }
    override suspend fun setOrderStatus(tenantId: UUID, id: UUID, status: PoStatus, approvedBy: UUID?) { pos[id] = pos[id]!!.copy(status = status, approvedBy = approvedBy) }
    override suspend fun addReceived(orderId: UUID, lineNo: Int, qty: BigDecimal) { val p = pos[orderId]!!; pos[orderId] = p.copy(lines = p.lines.map { if (it.lineNo == lineNo) it.copy(receivedQty = it.receivedQty + qty) else it }) }
    override suspend fun addBilled(orderId: UUID, subtotal: BigDecimal) { pos[orderId] = pos[orderId]!!.let { it.copy(billedSubtotal = it.billedSubtotal + subtotal) } }
    override suspend fun registerReceipt(tenantId: UUID, orderId: UUID, ref: String) = receipts.add(Triple(tenantId, orderId, ref))
    override suspend fun lockOrderCreation(tenantId: UUID) = Unit
    override suspend fun pendingByItem(tenantId: UUID) = pos.values.filter { it.tenantId == tenantId && it.status in setOf(PoStatus.DRAFT, PoStatus.APPROVED, PoStatus.PARTIAL) }.flatMap { it.lines }
        .groupBy { it.itemId }.mapValues { (_, l) -> l.fold(BigDecimal.ZERO) { s, x -> s + x.pending } }
    override suspend fun lastPurchaseByItem(tenantId: UUID) = pos.values.filter { it.tenantId == tenantId && it.status != PoStatus.CANCELLED }.sortedBy { it.number }
        .flatMap { o -> o.lines.map { it.itemId to (o.supplierId to it.unitCost) } }.toMap()
    override suspend fun insertBill(b: SupplierBill) = if (billsM.values.any { it.tenantId == b.tenantId && it.supplierId == b.supplierId && it.number == b.number }) false else { billsM[b.id] = b; true }
    override suspend fun bill(tenantId: UUID, id: UUID, lock: Boolean) = billsM[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun billByNumber(tenantId: UUID, supplierId: UUID, number: String) = billsM.values.firstOrNull { it.tenantId == tenantId && it.supplierId == supplierId && it.number == number }
    override suspend fun bills(tenantId: UUID, openOnly: Boolean) = billsM.values.filter { it.tenantId == tenantId && (!openOnly || it.outstanding.signum() > 0) }
    override suspend fun billsBetween(tenantId: UUID, from: LocalDate, to: LocalDate) = billsM.values.filter { it.tenantId == tenantId && it.billDate in from..to }
    override suspend fun setBillPaid(tenantId: UUID, id: UUID, paid: BigDecimal) { billsM[id] = billsM[id]!!.copy(paid = paid) }
    override suspend fun insertPayment(p: SupplierPayment) { pays += p }
}

class PurchasingTest {
    private fun bd(s: String) = BigDecimal(s)
    private val tenant = UUID.randomUUID(); private val owner = UUID.randomUUID(); private val bob = UUID.randomUUID(); private val carl = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val audit = InMemoryAudit(); private val grants = InMemoryErpGrants(); private val access = erpAccess(principal, grants, audit)
    private val glRepo = InMemoryGl()
    private val gl = GlService(access, glRepo, audit, DirectUnitOfWork, Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC))
    private val inv = InventoryService(access, InMemoryInventory(), audit, DirectUnitOfWork, gl)
    private val pur = PurchasingService(access, InMemoryPurchasing(), inv, gl, audit, DirectUnitOfWork, org.stuvvion.stuverp.core.port.output.approval.ApprovalGate.None)
    private val d = LocalDate.of(2026, 12, 10)
    private fun asUser(u: UUID) { principal.principal = AuthenticatedPrincipal(u, tenant, "MEMBER") }
    private fun asOwner() { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }
    private suspend fun bal(code: String): BigDecimal {
        val prev = principal.principal; asOwner()
        try { return gl.trialBalance(null, d.plusDays(60)).rows.firstOrNull { it.code == code }?.let { it.debit - it.credit } ?: BigDecimal.ZERO } finally { principal.principal = prev }
    }

    /** Owner crea; bob (PURCHASER) también podría; aprueba el controller carl. Devuelve (orden aprobada, bodega, ítem). */
    private suspend fun approvedOrder(qty: String = "10", cost: String = "5"): Triple<PurchaseOrder, UUID, UUID> {
        asOwner(); gl.seedChart()
        val w = inv.createWarehouse("W", "w"); val i = inv.createItem("A", "a", "UN", BigDecimal.ZERO)
        access.grant(bob, ErpRole.PURCHASER); access.grant(carl, ErpRole.FINANCE_CONTROLLER)
        asUser(bob)
        val s = pur.createSupplier("1790012345001", "Proveedor SA", "ventas@prov.ec", 30)
        val po = pur.createOrder(s.id, d, listOf(NewPoLine(i.id, bd(qty), bd(cost))))
        asUser(carl); return Triple(pur.approve(po.id), w.id, i.id)
    }

    @Test fun `flujo completo orden aprobacion recepcion factura con variacion y pago cuadra con el mayor`() = runBlocking {
        val (po, wh, _) = approvedOrder()                                    // 10 x 5 = 50
        asOwner(); access.grant(bob, ErpRole.WAREHOUSE_MANAGER); asUser(bob)
        pur.receive(po.id, "GR-1", wh, d, listOf(ReceiptLine(1, bd("10"))))
        assertEquals(PoStatus.RECEIVED, pur.order(po.id).status)
        assertEquals(0, bd("50").compareTo(bal("1.1.4.01"))); assertEquals(0, bd("-50").compareTo(bal("2.1.1.01")))
        val b = pur.registerBill(po.supplierId, po.id, "001-001-000000123", d, bd("52"), bd("7.80"))   // proveedor cobró 2 más; IVA 15% de 52
        assertEquals(d.plusDays(30), b.dueDate); assertEquals(0, bd("59.80").compareTo(b.total))
        assertEquals(0, bd("2").compareTo(bal("5.1")))                        // variación de precio
        assertEquals(0, bd("7.80").compareTo(bal("1.1.3.01")))
        assertEquals(0, bd("-59.80").compareTo(bal("2.1.1.01")))              // proveedores = total de la factura
        asOwner(); access.grant(bob, ErpRole.TREASURER); asUser(bob)
        val paid = pur.pay(b.id, bd("20"), d.plusDays(5)); assertEquals(BillStatus.PARTIAL, paid.status)
        assertEquals(0, bd("-39.80").compareTo(bal("2.1.1.01"))); assertEquals(0, bd("-20").compareTo(bal("1.1.1.02")))
        asOwner(); assertTrue(gl.trialBalance(null, d.plusDays(60)).balanced)
        Unit
    }

    @Test fun `quien crea la orden no la aprueba y los roles estan separados`() = runBlocking {
        approvedOrder(); asOwner(); access.grant(bob, ErpRole.FINANCE_CONTROLLER); asUser(bob)
        val s = pur.suppliers().first(); val i = inv.items().first()
        val po2 = pur.createOrder(s.id, d, listOf(NewPoLine(i.id, bd("1"), bd("1"))))
        assertThrows(GlForbiddenException::class.java) { runBlocking { pur.approve(po2.id) } }          // creador ≠ aprobador
        asUser(carl); pur.approve(po2.id)
        val bill = run { asOwner(); access.revoke(bob, ErpRole.FINANCE_CONTROLLER); asUser(bob); pur.registerBill(s.id, null, "F-9", d, bd("10"), bd("1.5"), "5.2.3") }
        assertThrows(GlForbiddenException::class.java) { runBlocking { pur.pay(bill.id, bd("1"), d) } }  // el comprador no paga
        assertThrows(GlForbiddenException::class.java) { runBlocking { pur.approve(po2.id) } }
        assertEquals(0, bd("10").compareTo(bal("5.2.3")))                     // factura de servicio sin orden va a la cuenta de gasto
        Unit
    }

    @Test fun `no se recibe mas de lo pedido, la recepcion es idempotente y las parciales mantienen el estado`() = runBlocking {
        val (po, wh, _) = approvedOrder("10", "5"); asOwner()
        pur.receive(po.id, "GR-1", wh, d, listOf(ReceiptLine(1, bd("4"))))
        pur.receive(po.id, "GR-1", wh, d, listOf(ReceiptLine(1, bd("4"))))                          // reintento: no duplica
        assertEquals(PoStatus.PARTIAL, pur.order(po.id).status); assertEquals(0, bd("4").compareTo(pur.order(po.id).lines[0].receivedQty))
        assertEquals(0, bd("20").compareTo(bal("1.1.4.01")))
        assertThrows(GlConflictException::class.java) { runBlocking { pur.receive(po.id, "GR-2", wh, d, listOf(ReceiptLine(1, bd("7")))) } }
        pur.receive(po.id, "GR-2b", wh, d, listOf(ReceiptLine(1, bd("6"))))   // (el fake no revierte la referencia fallida; en PostgreSQL sí)
        assertEquals(PoStatus.RECEIVED, pur.order(po.id).status)
        assertThrows(GlConflictException::class.java) { runBlocking { pur.receive(po.id, "GR-3", wh, d, listOf(ReceiptLine(1, bd("1")))) } }
        Unit
    }

    @Test fun `una orden sin aprobar no recibe y no se factura mercaderia no recibida ni se paga de mas`() = runBlocking {
        asOwner(); gl.seedChart(); val w = inv.createWarehouse("W", "w"); val i = inv.createItem("A", "a", "UN", BigDecimal.ZERO)
        val s = pur.createSupplier("1790012345001", "Proveedor SA", null); val po = pur.createOrder(s.id, d, listOf(NewPoLine(i.id, bd("2"), bd("10"))))
        assertThrows(GlConflictException::class.java) { runBlocking { pur.receive(po.id, "X", w.id, d, listOf(ReceiptLine(1, bd("1")))) } }
        access.grant(carl, ErpRole.FINANCE_CONTROLLER); asUser(carl); pur.approve(po.id); asOwner()
        assertThrows(GlConflictException::class.java) { runBlocking { pur.registerBill(s.id, po.id, "F1", d, bd("20"), bd("3")) } }   // nada recibido
        pur.receive(po.id, "GR", w.id, d, listOf(ReceiptLine(1, bd("2"))))
        val b = pur.registerBill(s.id, po.id, "F1", d, bd("20"), bd("3"))
        assertThrows(GlConflictException::class.java) { runBlocking { pur.registerBill(s.id, po.id, "F2", d, bd("20"), bd("3")) } }   // ya facturado
        assertThrows(GlConflictException::class.java) { runBlocking { pur.pay(b.id, bd("23.01"), d) } }
        assertEquals(BillStatus.PAID, pur.pay(b.id, bd("23"), d).status)
        assertThrows(GlConflictException::class.java) { runBlocking { pur.pay(b.id, bd("0.01"), d) } }
        Unit
    }

    @Test fun `antiguedad de saldos por vencimiento y validacion de RUC`() = runBlocking {
        asOwner(); gl.seedChart(); val s = pur.createSupplier("1790012345001", "Proveedor SA", null, 0)
        pur.registerBill(s.id, null, "A", LocalDate.of(2026, 12, 1), bd("100"), bd("0"), "5.2.6")      // vence 1-dic
        pur.registerBill(s.id, null, "B", LocalDate.of(2026, 9, 1), bd("50"), bd("0"), "5.2.6")        // vence 1-sep
        val r = pur.aging(LocalDate.of(2026, 12, 22)).single()
        assertEquals(0, bd("100").compareTo(r.d1to30)); assertEquals(0, bd("50").compareTo(r.over90)); assertEquals(0, bd("150").compareTo(r.total))
        assertThrows(GlValidationException::class.java) { runBlocking { pur.createSupplier("12345", "x", null) } }
        assertThrows(GlValidationException::class.java) { runBlocking { pur.createSupplier("9990012345001", "x", null) } }   // provincia inválida
        assertThrows(GlConflictException::class.java) { runBlocking { pur.createSupplier("1790012345001", "dup", null) } }
        Unit
    }
}
